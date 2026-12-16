package io.legado.app.ui.book.read.config

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens

/**
 * 已有听书抽屉内的参数内容；宿主负责条件渲染、持久化、服务命令与成功后的路由。
 *
 * [onSpeed] 依次接收跟随系统标记和旧 pref 进度 0..45，而非倍率。
 * 滑动过程仅改本地草稿，松手才提交；[onSaveDefaultTimer] 只保存默认分钟。
 * 所有提交均不调用 [onBack]，失败时可以保留原表单及 [ReadAloudParameterState.errorMessage]。
 * 外层必须提供当前听书色板及应用 typography；本组件不重建主题或窗口。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadAloudParameterPanel(
    modifier: Modifier = Modifier,
    state: ReadAloudParameterState,
    onMode: (Boolean) -> Unit,
    onSpeed: (Boolean, Int) -> Unit,
    onTimerMinutes: (Int) -> Unit,
    onTimerChapters: (Int) -> Unit,
    onSaveDefaultTimer: (Int) -> Unit,
    onBack: () -> Unit,
    onEngine: () -> Unit,
) {
    var draft by rememberSaveable(
        state.sessionKey, state.page, stateSaver = ReadAloudParameterDraftSaver,
    ) { mutableStateOf(ReadAloudParameterDraft.from(state)) }
    var validationAttempted by rememberSaveable(state.sessionKey, state.page) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    val requestBack: () -> Unit = {
        // 面板返回按钮与系统 Back 同序：先收键盘，下一次才离开子路由。
        keyboard?.hide()
        focus.clearFocus()
        if (!imeVisible) onBack()
    }
    BackHandler(onBack = requestBack)
    Column(
        modifier = modifier.fillMaxWidth().imePadding()
            .verticalScroll(rememberScrollState())
            .padding(AppDimens.panelRowHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(AppDimens.panelSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        ) {
            IconButton(onClick = requestBack, modifier = Modifier.size(AppDimens.bookInfoTouchTarget)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.tts_parameters_v10_back),
                    modifier = Modifier.size(AppDimens.panelRowIconSize),
                )
            }
            Text(
                text = stringResource(when (state.page) {
                    ReadAloudParameterPage.MODE -> R.string.tts_parameters_v10_mode
                    ReadAloudParameterPage.SPEED -> R.string.tts_parameters_v10_speed
                    ReadAloudParameterPage.TIMER -> R.string.tts_parameters_v10_timer
                }),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        state.errorMessage?.takeIf { it.isNotBlank() }?.let {
            Text(text = it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (state.submitting || state.modeChanging) {
            Text(
                stringResource(R.string.tts_parameters_v10_submitting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        key(state.sessionKey, state.page) {
            when (state.page) {
                ReadAloudParameterPage.MODE -> ReadAloudParameterModePanel(
                    state = state,
                    onMode = onMode,
                    onEngine = { keyboard?.hide(); focus.clearFocus(); onEngine() },
                )
                ReadAloudParameterPage.SPEED -> ReadAloudParameterSpeedPanel(
                    state = state,
                    draft = draft,
                    onDraft = { draft = it },
                    onCommit = {
                        ReadAloudParameterRules.speed(draft, state)?.let { onSpeed(it.followsSystem, it.progress) }
                    },
                    onFollow = { follows ->
                        draft = draft.copy(followsSystemSpeed = follows)
                        ReadAloudParameterRules.speed(draft, state)?.let { onSpeed(it.followsSystem, it.progress) }
                    },
                )
                ReadAloudParameterPage.TIMER -> ReadAloudParameterTimerPanel(
                    state = state,
                    draft = draft,
                    validationAttempted = validationAttempted,
                    onDraft = { draft = it; if (it.minutesInput.isNotEmpty() || it.chaptersInput.isNotEmpty()) validationAttempted = false },
                    onCommitMinutes = {
                        validationAttempted = true
                        if (!state.submitting) ReadAloudParameterRules.minutes(draft.minutesInput)?.let(onTimerMinutes)
                    },
                    onCommitChapters = {
                        validationAttempted = true
                        if (!state.submitting) ReadAloudParameterRules.chapters(draft.chaptersInput, state)?.let(onTimerChapters)
                    },
                    onSaveDefault = {
                        validationAttempted = true
                        if (!state.submitting) ReadAloudParameterRules.minutes(draft.minutesInput)?.let(onSaveDefaultTimer)
                    },
                )
            }
        }
    }
}

// 只存用户草稿，不随倒计时/章节快照重置；sessionKey/page 的变化才丢弃旧目标输入。
private val ReadAloudParameterDraftSaver: Saver<ReadAloudParameterDraft, Any> = listSaver(
    save = { listOf(it.followsSystemSpeed, it.speedProgress, it.timerUnit.name, it.minutesInput, it.chaptersInput) },
    restore = {
        ReadAloudParameterDraft(
            followsSystemSpeed = it[0] as Boolean,
            speedProgress = it[1] as Int,
            timerUnit = ReadAloudParameterTimerUnit.valueOf(it[2] as String),
            minutesInput = it[3] as String,
            chaptersInput = it[4] as String,
        )
    },
)

/** 观察同一滑条的指针完成，不消费事件，也不替换 Material 的拖动与无障碍操作。 */
@Composable
internal fun rememberReadAloudParameterSliderGuard(
    scopeKey: String,
    onStart: () -> Unit,
    onRestore: () -> Unit,
    onCommit: () -> Unit,
): ReadAloudParameterSliderGuard {
    val currentStart = rememberUpdatedState(onStart)
    val currentRestore = rememberUpdatedState(onRestore)
    val currentCommit = rememberUpdatedState(onCommit)
    val currentScope = rememberUpdatedState(scopeKey)
    val guard = remember(scopeKey) {
        ReadAloudParameterSliderGuard(
            onStart = { if (currentScope.value == scopeKey) currentStart.value() },
            onRestore = { if (currentScope.value == scopeKey) currentRestore.value() },
            onCommit = { if (currentScope.value == scopeKey) currentCommit.value() },
        )
    }
    DisposableEffect(guard) { onDispose { guard.cancel() } }
    return guard
}

/** Press Cancel 也会出现在转入正常拖动时，仅实际拖动取消和原指针取消才回滚。 */
internal class ReadAloudParameterSliderGuard(
    private val onStart: () -> Unit,
    private val onRestore: () -> Unit,
    private val onCommit: () -> Unit,
) {
    private val gesture = ReadAloudParameterGesture()
    private val materialInteractions = MutableInteractionSource()
    val interactionSource: MutableInteractionSource = object : MutableInteractionSource {
        override val interactions = materialInteractions.interactions

        override suspend fun emit(interaction: Interaction) {
            if (interaction is DragInteraction.Cancel) cancel()
            materialInteractions.emit(interaction)
        }

        override fun tryEmit(interaction: Interaction): Boolean {
            if (interaction is DragInteraction.Cancel) cancel()
            return materialInteractions.tryEmit(interaction)
        }
    }

    fun begin() {
        onStart()
        gesture.begin()
    }

    fun preview() = gesture.preview()
    fun finish() = apply(gesture.finish())
    fun release() = apply(gesture.release())
    fun cancel() = apply(gesture.cancel())

    private fun apply(result: ReadAloudParameterGestureResult) {
        when (result) {
            ReadAloudParameterGestureResult.COMMIT -> onCommit()
            ReadAloudParameterGestureResult.RESTORE -> onRestore()
            ReadAloudParameterGestureResult.NONE -> Unit
        }
    }
}

internal fun Modifier.readAloudParameterSliderGesture(guard: ReadAloudParameterSliderGuard): Modifier =
    pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            guard.begin()
            var released = false
            try {
                var pressed = true
                while (pressed) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id }
                    when {
                        change == null -> { guard.cancel(); pressed = false }
                        !change.pressed -> {
                            if (change.isConsumed) guard.cancel()
                            // 等组件处理本次抬手后再放行提交，取消中的末帧预览仍被拒绝。
                            awaitPointerEvent(PointerEventPass.Final)
                            released = true
                            guard.release()
                            pressed = false
                        }
                        change.isConsumed -> guard.cancel()
                    }
                }
            } finally {
                if (!released) {
                    guard.cancel()
                    guard.release()
                }
            }
        }
    }
