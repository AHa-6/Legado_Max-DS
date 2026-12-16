package io.legado.app.ui.book.read.config

import kotlin.math.roundToInt

internal enum class ReadAloudParameterPage { MODE, SPEED, TIMER }

internal enum class ReadAloudParameterTimerUnit { MINUTES, CHAPTERS }

/**
 * 同一听书抽屉的参数快照，由宿主提供已提交值和能力，不依赖配置或播放服务。
 *
 * [sessionKey] 必须随书籍/实际引擎会话变化，避免旧草稿提交到新目标。
 * [speedProgress] 和 [systemSpeedProgress] 是旧 pref 的 0..45 进度；不是倍率。
 * [timerMinutes]、[timerChapters] 的 0 表示关闭；[defaultTimerMinutes] 仅用于预填。
 * [errorMessage] 表示宿主提交失败，面板不会因此关闭，也不会清除用户输入。
 */
internal data class ReadAloudParameterState(
    val sessionKey: String = "",
    val page: ReadAloudParameterPage = ReadAloudParameterPage.MODE,
    val multiVoice: Boolean = false,
    val multiVoiceSupported: Boolean = false,
    val modeChanging: Boolean = false,
    val speedProgress: Int = 5,
    val followsSystemSpeed: Boolean = false,
    val systemSpeedProgress: Int = 5,
    val timerMinutes: Int = 0,
    val timerChapters: Int = 0,
    val defaultTimerMinutes: Int = 0,
    val chapterIndex: Int = -1,
    val chapterCount: Int = 0,
    val engineLabel: String = "",
    val canChooseEngine: Boolean = false,
    val submitting: Boolean = false,
    val errorMessage: String? = null,
) {
    val remainingChapters: Int
        get() = ReadAloudParameterRules.remainingChapters(chapterIndex, chapterCount)
}

internal data class ReadAloudParameterSpeed(val followsSystem: Boolean, val progress: Int)

/** 预览是值对象，只有宿主收到显式回调才能持久化或通知服务。 */
internal data class ReadAloudParameterDraft(
    val followsSystemSpeed: Boolean = false,
    val speedProgress: Int = 5,
    val timerUnit: ReadAloudParameterTimerUnit = ReadAloudParameterTimerUnit.MINUTES,
    val minutesInput: String = "0",
    val chaptersInput: String = "0",
) {
    fun previewSpeed(progress: Float): ReadAloudParameterDraft =
        if (progress.isFinite()) copy(speedProgress = progress.coerceIn(0f, ReadAloudParameterRules.MAX_SPEED_PROGRESS.toFloat()).roundToInt()) else this

    fun previewMinutes(minutes: Float): ReadAloudParameterDraft =
        if (minutes.isFinite()) copy(minutesInput = minutes.coerceIn(0f, ReadAloudParameterRules.MAX_MINUTES.toFloat()).roundToInt().toString()) else this

    companion object {
        fun from(state: ReadAloudParameterState) = ReadAloudParameterDraft(
            followsSystemSpeed = state.followsSystemSpeed,
            speedProgress = state.speedProgress.coerceIn(0, ReadAloudParameterRules.MAX_SPEED_PROGRESS),
            timerUnit = if (state.timerChapters > 0) ReadAloudParameterTimerUnit.CHAPTERS
            else ReadAloudParameterTimerUnit.MINUTES,
            minutesInput = (state.timerMinutes.takeIf { it > 0 } ?: state.defaultTimerMinutes)
                .coerceIn(0, ReadAloudParameterRules.MAX_MINUTES).toString(),
            chaptersInput = state.timerChapters.coerceIn(0, state.remainingChapters).toString(),
        )
    }
}

/** 沿用播放器旧参数范围；解析失败返回 null，不能把非法输入静默当成关闭。 */
internal object ReadAloudParameterRules {
    const val MAX_SPEED_PROGRESS = 45
    const val MAX_MINUTES = 180

    fun speedMultiplier(progress: Int): Float =
        (progress.coerceIn(0, MAX_SPEED_PROGRESS) + 5) / 10f

    fun remainingChapters(chapterIndex: Int, chapterCount: Int): Int =
        (chapterCount.coerceAtLeast(0) - chapterIndex.coerceAtLeast(0)).coerceAtLeast(0)

    fun minutes(input: String): Int? = wholeNumber(input, MAX_MINUTES)

    fun chapters(input: String, state: ReadAloudParameterState): Int? =
        wholeNumber(input, state.remainingChapters)

    fun speed(draft: ReadAloudParameterDraft, state: ReadAloudParameterState): ReadAloudParameterSpeed? {
        if (state.submitting || draft.speedProgress !in 0..MAX_SPEED_PROGRESS) return null
        return ReadAloudParameterSpeed(draft.followsSystemSpeed, draft.speedProgress)
    }

    fun canSelectMode(state: ReadAloudParameterState, multiVoice: Boolean): Boolean =
        !state.submitting && !state.modeChanging && state.multiVoice != multiVoice &&
            (!multiVoice || state.multiVoiceSupported)

    private fun wholeNumber(input: String, maximum: Int): Int? {
        val text = input.trim()
        if (text.isEmpty() || text.any { it !in '0'..'9' }) return null
        return text.toIntOrNull()?.takeIf { it in 0..maximum }
    }
}

internal enum class ReadAloudParameterGestureResult { NONE, COMMIT, RESTORE }

/** 正常释放和组件完成回调都到齐后才提交；取消使迟到完成回调失效。 */
internal class ReadAloudParameterGesture {
    private enum class Phase { IDLE, ACTIVE, RELEASED, CANCELLED, FINISHED }

    private var phase = Phase.IDLE
    private var completionRequested = false

    fun begin() {
        phase = Phase.ACTIVE
        completionRequested = false
    }

    fun preview(): Boolean {
        if (phase == Phase.CANCELLED) return false
        if (phase == Phase.FINISHED) phase = Phase.IDLE
        return true
    }

    fun finish(): ReadAloudParameterGestureResult = when (phase) {
        Phase.ACTIVE -> {
            completionRequested = true
            ReadAloudParameterGestureResult.NONE
        }
        Phase.IDLE, Phase.RELEASED -> {
            phase = Phase.FINISHED
            ReadAloudParameterGestureResult.COMMIT
        }
        Phase.CANCELLED, Phase.FINISHED -> ReadAloudParameterGestureResult.NONE
    }

    fun release(): ReadAloudParameterGestureResult {
        if (phase == Phase.CANCELLED) {
            phase = Phase.FINISHED
            return ReadAloudParameterGestureResult.NONE
        }
        if (phase != Phase.ACTIVE) return ReadAloudParameterGestureResult.NONE
        phase = if (completionRequested) Phase.FINISHED else Phase.RELEASED
        return if (completionRequested) ReadAloudParameterGestureResult.COMMIT
        else ReadAloudParameterGestureResult.NONE
    }

    fun cancel(): ReadAloudParameterGestureResult {
        if (phase != Phase.ACTIVE && phase != Phase.RELEASED) return ReadAloudParameterGestureResult.NONE
        phase = Phase.CANCELLED
        completionRequested = false
        return ReadAloudParameterGestureResult.RESTORE
    }
}
