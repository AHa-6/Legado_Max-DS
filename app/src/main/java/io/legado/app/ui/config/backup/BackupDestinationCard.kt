package io.legado.app.ui.config.backup

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import kotlin.math.max
import kotlin.math.min

private const val MIN_SURFACE_CONTRAST = 1.1f
private const val MIN_BORDER_CONTRAST = 3f
private const val MIN_CONTENT_CONTRAST = 4.5f
private const val SURFACE_TINT_FRACTION = 0.08f
private const val BORDER_TINT_FRACTION = 0.5f
private const val LUMINANCE_OFFSET = 0.05f

/** 备份和恢复共用入口；表面与描边同时区分层次，灰阶下也不依赖阴影或强调色。 */
@Composable
internal fun BackupDestinationCard(
    modifier: Modifier = Modifier,
    @StringRes label: Int,
    @DrawableRes icon: Int,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val sheetColor = scheme.surface
    val sheetContent = readableContentColor(scheme.onSurface, sheetColor)
    val themeContainer = scheme.surfaceContainerHigh.compositeOver(sheetColor)
    val tintedContainer = sheetContent.copy(alpha = SURFACE_TINT_FRACTION).compositeOver(sheetColor)
    // 纯白/纯黑主题会把 surfaceContainer 系列压成同色，不能仅更换色板令牌。
    val containerColor = when {
        contrastRatio(themeContainer, sheetColor) >= MIN_SURFACE_CONTRAST -> themeContainer
        contrastRatio(tintedContainer, sheetColor) >= MIN_SURFACE_CONTRAST -> tintedContainer
        else -> contrastFallbackColor(sheetColor)
    }
    val contentColor = readableContentColor(scheme.onSurface, containerColor)
    val themeBorder = scheme.outline.compositeOver(containerColor)
    val contrastBorder = contentColor.copy(alpha = BORDER_TINT_FRACTION).compositeOver(containerColor)
    val borderColor = when {
        hasVisibleBorder(themeBorder, containerColor, sheetColor) -> themeBorder
        hasVisibleBorder(contrastBorder, containerColor, sheetColor) -> contrastBorder
        else -> contentColor
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = AppDimens.backupTargetCardMinHeight)
            .semantics(mergeDescendants = true) { role = Role.Button },
        shape = composePanelShape(),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        border = BorderStroke(AppDimens.dividerThickness, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppDimens.screenPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelRowTrailingSpacing),
        ) {
            Image(
                painter = painterResource(icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(contentColor),
                modifier = Modifier.size(AppDimens.backupTargetIconSize),
            )
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

// 高饱和主题的前景混色可能只改变色相，比较实际混合结果再取可区分的明暗方向。
private fun contrastFallbackColor(sheet: Color): Color {
    val darker = Color.Black.copy(alpha = SURFACE_TINT_FRACTION).compositeOver(sheet)
    val lighter = Color.White.copy(alpha = SURFACE_TINT_FRACTION).compositeOver(sheet)
    return if (contrastRatio(darker, sheet) >= contrastRatio(lighter, sheet)) darker else lighter
}

private fun hasVisibleBorder(border: Color, container: Color, sheet: Color): Boolean =
    contrastRatio(border, container) >= MIN_BORDER_CONTRAST &&
        contrastRatio(border, sheet) >= MIN_BORDER_CONTRAST

private fun readableContentColor(preferred: Color, background: Color): Color {
    val opaque = preferred.copy(alpha = 1f)
    if (contrastRatio(opaque, background) >= MIN_CONTENT_CONTRAST) return opaque
    return if (contrastRatio(Color.Black, background) >= contrastRatio(Color.White, background)) {
        Color.Black
    } else {
        Color.White
    }
}

private fun contrastRatio(first: Color, second: Color): Float {
    val firstLuminance = first.luminance()
    val secondLuminance = second.luminance()
    return (max(firstLuminance, secondLuminance) + LUMINANCE_OFFSET) /
        (min(firstLuminance, secondLuminance) + LUMINANCE_OFFSET)
}
