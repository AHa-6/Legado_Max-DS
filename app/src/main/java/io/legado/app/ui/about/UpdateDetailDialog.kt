package io.legado.app.ui.about

import android.text.method.LinkMovementMethod
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import io.legado.app.R
import io.legado.app.help.InnerBrowserLinkResolver
import io.legado.app.lib.theme.eInkGrayscale
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.theme.pageCardContainerColor
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.ui.theme.pageTopBarColors
import io.legado.app.ui.widget.text.ScrollTextView
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.MarkwonConfiguration
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.html.HtmlPlugin
import io.noties.markwon.image.glide.GlideImagesPlugin

/** 选包窗口叠加在详情上方，保留原生正文的选择、滚动与链接处理。 */
@Composable
internal fun UpdateDialogContent(
    title: String,
    updateLog: String,
    downloadUrl: String?,
    fileName: String?,
    apkSize: Long,
    apkDigest: String?,
    loading: Boolean,
    onShowPackages: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        BackHandler(onBack = onDismiss)
        Surface(
            modifier = Modifier.eInkGrayscale().fillMaxWidth().wrapContentHeight(),
            shape = composePanelShape(),
            color = pageCardContainerColor(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                UpdateDialogToolbar(
                    title = title,
                    loading = loading,
                    onDismiss = onDismiss,
                    onShowPackages = onShowPackages,
                    onDownload = if (downloadUrl != null && fileName != null) {
                        {
                            if (context.startUpdateDownload(downloadUrl, fileName, apkSize, apkDigest)) onDismiss()
                        }
                    } else null,
                )
                if (loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                UpdateNotes(updateLog)
            }
        }
    }
}

/** 时间戳标题比原来的点分版本号长，窄屏时让顶栏随文字增高，给操作按钮留足空间。 */
@Composable
private fun UpdateDialogToolbar(
    title: String,
    loading: Boolean,
    onDismiss: () -> Unit,
    onShowPackages: () -> Unit,
    onDownload: (() -> Unit)?,
) {
    var overflowExpanded by remember { mutableStateOf(false) }
    val colors = pageTopBarColors()
    Row(
        modifier = Modifier.pageTopBarBackground(colors).heightIn(min = AppDimens.topBarHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onDismiss) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = colors.contentColor)
        }
        Text(
            text = title,
            modifier = Modifier.weight(1f).padding(vertical = AppDimens.panelRowVerticalPadding),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colors.contentColor,
        )
        if (onDownload != null) {
            IconButton(onClick = onDownload) {
                Icon(Icons.Filled.Download, stringResource(R.string.action_download), tint = colors.contentColor)
            }
        }
        Box {
            IconButton(onClick = { overflowExpanded = true }, enabled = !loading) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.more_menu), tint = colors.contentColor)
            }
            DropdownMenu(expanded = overflowExpanded, onDismissRequest = { overflowExpanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.all_versions)) },
                    onClick = {
                        overflowExpanded = false
                        onShowPackages()
                    },
                )
            }
        }
    }
}

/** ScrollTextView 自带惯性滚动与文字选择，Markdown 继续使用内置浏览器、图片、HTML 和表格插件。 */
@Composable
private fun UpdateNotes(updateLog: String) {
    val context = LocalContext.current
    val maxHeight = (LocalConfiguration.current.screenHeightDp * AppDimens.UPDATE_NOTES_HEIGHT_FRACTION).dp
    val bodyColor = MaterialTheme.colorScheme.onSurfaceVariant
    val markwon = remember(context) {
        Markwon.builder(context)
            .usePlugin(object : AbstractMarkwonPlugin() {
                override fun configureConfiguration(builder: MarkwonConfiguration.Builder) {
                    builder.linkResolver(InnerBrowserLinkResolver)
                }
            })
            .usePlugin(GlideImagesPlugin.create(context))
            .usePlugin(HtmlPlugin.create())
            .usePlugin(TablePlugin.create(context))
            .build()
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).padding(AppDimens.updateNotesPadding),
        factory = { ctx ->
            ScrollTextView(ctx, null).apply {
                // 开启可选择会覆盖原有的 LinkMovementMethod。
                setTextIsSelectable(true)
                movementMethod = LinkMovementMethod.getInstance()
            }
        },
        update = { textView ->
            textView.setTextColor(bodyColor.toArgb())
            // 等宽度确定后再排版和量图，列表开关引起的重组无需重排正文。
            if (textView.tag != updateLog) {
                textView.tag = updateLog
                textView.post {
                    if (textView.tag == updateLog) markwon.setMarkdown(textView, updateLog)
                }
            }
        },
    )
}
