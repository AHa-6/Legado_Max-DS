package io.legado.app.ui.config.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.help.config.WelcomePackageConfig
import io.legado.app.ui.config.widget.ConfigActionButton
import io.legado.app.ui.config.widget.ConfigAddBottomBar
import io.legado.app.ui.config.widget.ConfigDialogRow
import io.legado.app.ui.config.widget.ConfigEditDialogFrame
import io.legado.app.ui.config.widget.ConfigItemMoreButton
import io.legado.app.ui.config.widget.ConfigList
import io.legado.app.ui.config.widget.ConfigManageCard
import io.legado.app.ui.config.widget.ConfigManageScaffold
import io.legado.app.ui.config.widget.ConfigMenuItem
import io.legado.app.ui.config.widget.DayNightPager
import io.legado.app.ui.config.widget.rememberSharedConfigManageState
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.ui.widget.components.AppSearchBar
import io.legado.app.ui.widget.components.VerticalScrollbar
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog
import io.legado.app.ui.widget.components.dialog.AppRadioChoiceDialog

/** 开屏管理页的对外回调（避免 Screen 参数超过 5 个）。 */
data class WelcomeManageActions(
    val onBackClick: () -> Unit = {},
    val onToast: (Int) -> Unit = {},
    val onToastMsg: (String) -> Unit = {},
    val onPickImage: () -> Unit = {},
)

/**
 * 开屏管理页（Compose 重写版）。
 *
 * 结构对齐顶栏/底栏/主题管理：ConfigManageScaffold + DayNightPager + ConfigManageCard，
 * 日/夜 Tab 与其他管理页共享（[rememberSharedConfigManageState]）。
 * 保留搜索框：按名称过滤当前 Tab 下的条目。
 *
 * 与其余管理页的差异：开屏包不支持多选批量操作（无置顶/导出/分享语义），
 * 因此没有多选模式，长按直接弹出「更多」菜单同款操作。
 */
@Composable
fun WelcomeManageScreen(
    viewModel: WelcomeManageViewModel,
    actions: WelcomeManageActions,
    modifier: Modifier = Modifier,
) {
    val state = rememberSharedConfigManageState()
    var searchQuery by remember { mutableStateOf("") }
    val items by viewModel.items.collectAsState()
    val activeDirs by viewModel.activeDirs.collectAsState()
    val draft by viewModel.draft.collectAsState()
    val isEditing by viewModel.isEditing.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingDelete by remember { mutableStateOf<WelcomePackageConfig.Entry?>(null) }

    val isNight = state.tab.isNight
    LaunchedEffect(isNight) { viewModel.load(isNight) }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    is WelcomeEvent.Toast -> actions.onToast(event.resId)
                    is WelcomeEvent.ToastMsg -> actions.onToastMsg(event.msg)
                }
            }
        }
    }

    val dayItems = remember(items, searchQuery) {
        items.filter {
            !it.config.isNightMode &&
                it.config.name.contains(searchQuery.trim(), ignoreCase = true)
        }
    }
    val nightItems = remember(items, searchQuery) {
        items.filter {
            it.config.isNightMode &&
                it.config.name.contains(searchQuery.trim(), ignoreCase = true)
        }
    }

    ConfigManageScaffold(
        title = stringResource(R.string.welcome_manage),
        // 开屏包无批量操作，恒为非多选态
        isMultiSelectMode = false,
        onBackClick = actions.onBackClick,
        onExitMultiSelect = {},
        modifier = modifier,
        bottomBar = {
            ConfigAddBottomBar(
                text = stringResource(R.string.add_welcome),
                onClick = viewModel::startCreate,
            )
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            AppSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                hint = stringResource(R.string.search),
            )
            DayNightPager(
                state = state,
                onTabChange = state::switchTab,
                summaryText = stringResource(R.string.welcome_manage_summary),
                dayContent = {
                    WelcomeList(
                        items = dayItems,
                        activeDir = activeDirs[false],
                        onApply = viewModel::apply,
                        onEdit = viewModel::startEdit,
                        onDelete = { pendingDelete = it },
                    )
                },
                nightContent = {
                    WelcomeList(
                        items = nightItems,
                        activeDir = activeDirs[true],
                        onApply = viewModel::apply,
                        onEdit = viewModel::startEdit,
                        onDelete = { pendingDelete = it },
                    )
                },
            )
        }
    }

    draft?.let { config ->
        WelcomeEditDialog(
            config = config,
            isEditing = isEditing,
            callbacks = WelcomeEditCallbacks(
                onDraftChange = viewModel::updateDraft,
                onPickImage = actions.onPickImage,
                onClearImage = viewModel::clearImage,
                onSave = viewModel::saveDraft,
                onDismiss = viewModel::cancelDraft,
            ),
        )
    }

    pendingDelete?.let { entry ->
        AppConfirmDialog(
            title = stringResource(R.string.delete),
            text = stringResource(R.string.sure_del),
            confirmText = stringResource(R.string.ok),
            destructive = true,
            onConfirm = {
                viewModel.delete(entry)
                pendingDelete = null
            },
            onDismissRequest = { pendingDelete = null },
        )
    }
}

@Composable
private fun WelcomeList(
    items: List<WelcomePackageConfig.Entry>,
    activeDir: String?,
    onApply: (WelcomePackageConfig.Entry) -> Unit,
    onEdit: (WelcomePackageConfig.Entry) -> Unit,
    onDelete: (WelcomePackageConfig.Entry) -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier = Modifier.fillMaxSize()) {
        ConfigList(
            items = items,
            listState = listState,
            itemKey = { it.dirName + if (it.config.isNightMode) "_n" else "_d" },
            itemContent = { entry ->
                WelcomeCard(
                    entry = entry,
                    isCurrent = entry.dirName == activeDir,
                    onApply = { onApply(entry) },
                    onEdit = { onEdit(entry) },
                    onDelete = { onDelete(entry) },
                )
            },
        )
        VerticalScrollbar(
            state = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun WelcomeCard(
    entry: WelcomePackageConfig.Entry,
    isCurrent: Boolean,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val summary = buildString {
        if (entry.imageFile != null) {
            append(stringResource(R.string.background_image))
            append(" · ")
        }
        if (entry.config.showText) {
            append(stringResource(R.string.show_welcome_text))
            append(" · ")
        }
        if (entry.config.showIcon) {
            append(stringResource(R.string.show_icon))
            append(" · ")
        }
        append(stringResource(R.string.welcome_show_time_ms, entry.config.showTime))
    }
    ConfigManageCard(
        title = entry.config.name,
        summary = summary,
        isCurrent = isCurrent,
        showBuiltinBadge = entry.isBuiltin,
        isMultiSelectMode = false,
        isSelected = false,
        actions = {
            ConfigActionButton(
                // 与气泡/顶栏/底栏一致：应用后按钮文案变为「已应用」，标题右侧只留纯标识圆点
                text = stringResource(if (isCurrent) R.string.applied else R.string.apply),
                onClick = onApply,
                highlighted = isCurrent,
            )
            if (!entry.isBuiltin) {
                ConfigActionButton(
                    text = stringResource(R.string.edit),
                    onClick = onEdit,
                )
            }
            ConfigItemMoreButton(
                items = buildList {
                    add(
                        ConfigMenuItem(
                            stringResource(if (isCurrent) R.string.applied else R.string.apply),
                            onApply,
                        )
                    )
                    if (!entry.isBuiltin) {
                        add(ConfigMenuItem(stringResource(R.string.edit), onEdit))
                        if (!isCurrent) {
                            add(ConfigMenuItem(stringResource(R.string.delete), onDelete))
                        }
                    }
                },
            )
        },
    )
}

/**
 * 开屏编辑弹窗的回调集合（避免 Composable 参数超过 5 个，与 NavigationBarEditCallbacks 同款）。
 */
data class WelcomeEditCallbacks(
    val onDraftChange: ((WelcomePackageConfig.Config) -> WelcomePackageConfig.Config) -> Unit,
    val onPickImage: () -> Unit,
    val onClearImage: () -> Unit,
    val onSave: () -> Unit,
    val onDismiss: () -> Unit,
)

/**
 * 开屏编辑弹窗。
 *
 * 表单项与旧版一致：名称、背景图（选择/删除）、显示文字开关、显示图标开关、显示时间滑条。
 * 显示时间直接内嵌滑条行（0..800ms，0 = 不显示欢迎页），不再像旧版那样弹二级 SeekBar 布局。
 */
@Composable
private fun WelcomeEditDialog(
    config: WelcomePackageConfig.Config,
    isEditing: Boolean,
    callbacks: WelcomeEditCallbacks,
) {
    val onDraftChange = callbacks.onDraftChange
    val onPickImage = callbacks.onPickImage
    val onClearImage = callbacks.onClearImage
    val hasImage = !config.imagePath.isNullOrBlank()
    // 图片操作选择弹窗（选择图片 / 删除），与顶栏编辑弹窗的壁纸行同款交互
    var imagePickerVisible by remember { mutableStateOf(false) }
    ConfigEditDialogFrame(
        title = stringResource(if (isEditing) R.string.edit else R.string.add),
        onDismissRequest = callbacks.onDismiss,
        // 保存失败（如重名）时 ViewModel 不清空草稿，弹窗保持打开
        onConfirm = callbacks.onSave,
        confirmEnabled = config.name.isNotBlank(),
    ) {
        OutlinedTextField(
            value = config.name,
            onValueChange = { name -> onDraftChange { it.copy(name = name) } },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.name)) },
        )
        ConfigDialogRow(
            title = stringResource(R.string.background_image),
            value = stringResource(
                if (hasImage) R.string.top_bar_wallpaper_selected
                else R.string.top_bar_wallpaper_unselected,
            ),
            onClick = { imagePickerVisible = true },
        )
        WelcomeSwitchRow(
            title = stringResource(R.string.show_welcome_text),
            checked = config.showText,
            onCheckedChange = { checked -> onDraftChange { it.copy(showText = checked) } },
        )
        WelcomeSwitchRow(
            title = stringResource(R.string.show_icon),
            checked = config.showIcon,
            onCheckedChange = { checked -> onDraftChange { it.copy(showIcon = checked) } },
        )
        WelcomeShowTimeRow(
            showTime = config.showTime,
            onChange = { time -> onDraftChange { it.copy(showTime = time) } },
        )
    }

    if (imagePickerVisible) {
        AppRadioChoiceDialog(
            title = stringResource(R.string.background_image),
            options = buildList {
                add(stringResource(R.string.select_image))
                if (hasImage) add(stringResource(R.string.delete_image))
            },
            selectedIndex = -1,
            onSelect = { index ->
                imagePickerVisible = false
                if (index == 0) {
                    onPickImage()
                } else {
                    onClearImage()
                }
            },
            onDismissRequest = { imagePickerVisible = false },
        )
    }
}

/** 弹窗内的「标题 + 摘要 + 开关」行，样式与气泡页 ForceSoftwareBubbleRow 同族。 */
@Composable
private fun WelcomeSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(composePanelShape())
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable { onCheckedChange(!checked) }
            .padding(
                horizontal = AppDimens.panelRowHorizontalPadding,
                vertical = AppDimens.panelRowVerticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(AppDimens.panelRowTitleSpacing))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

/** 弹窗内的显示时间滑条行：标题 + 摘要在上，滑条在下（与旧版竖排布局一致）。 */
@Composable
private fun WelcomeShowTimeRow(
    showTime: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = showTime.coerceIn(0, WelcomePackageConfig.MAX_SHOW_TIME)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(composePanelShape())
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(
                horizontal = AppDimens.panelRowHorizontalPadding,
                vertical = AppDimens.panelRowVerticalPadding,
            ),
    ) {
        Text(
            text = stringResource(R.string.welcome_show_time),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.welcome_show_time_summary),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onChange((clamped - 50).coerceAtLeast(0)) }) {
                Text(stringResource(R.string.reduce))
            }
            Slider(
                value = clamped.toFloat(),
                onValueChange = { onChange(it.toInt()) },
                valueRange = 0f..WelcomePackageConfig.MAX_SHOW_TIME.toFloat(),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    onChange((clamped + 50).coerceAtMost(WelcomePackageConfig.MAX_SHOW_TIME))
                },
            ) {
                Text(stringResource(R.string.plus))
            }
        }
        Text(
            text = stringResource(R.string.welcome_show_time_ms, clamped),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}