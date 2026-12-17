package io.legado.app.ui.book.read.config

import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 只包含已提交的实际会话值；不接受引擎列表当前浏览的草稿。 */
internal data class ReadAloudDrawerParameterSnapshot(
    val bookUrl: String,
    val engineKey: String,
    val readerBookUrl: String?,
    val activeBookUrl: String?,
    val serviceRunning: Boolean,
    val paused: Boolean,
    val chapterIndex: Int,
    val chapterCount: Int,
    val multiVoice: Boolean = false,
    val multiVoiceSupported: Boolean = false,
    val engineLabel: String = "",
    val speedProgress: Int = 5,
    val followsSystemSpeed: Boolean = false,
    val timerMinutes: Int = 0,
    val timerChapters: Int = 0,
    val defaultTimerMinutes: Int = 0,
) {
    val controlsTarget: Boolean
        get() = bookUrl == (if (serviceRunning) activeBookUrl else readerBookUrl)

    fun sameTarget(other: ReadAloudDrawerParameterSnapshot): Boolean =
        bookUrl == other.bookUrl && engineKey == other.engineKey &&
            serviceRunning == other.serviceRunning && activeBookUrl == other.activeBookUrl &&
            readerBookUrl == other.readerBookUrl && controlsTarget && other.controlsTarget
}

internal sealed interface ReadAloudDrawerParameterCommand {
    data class Mode(val multiVoice: Boolean) : ReadAloudDrawerParameterCommand
    data class Speed(val followsSystem: Boolean, val progress: Int) : ReadAloudDrawerParameterCommand
    data class Minutes(val value: Int) : ReadAloudDrawerParameterCommand
    data class Chapters(val value: Int) : ReadAloudDrawerParameterCommand
    data class DefaultTimer(val value: Int) : ReadAloudDrawerParameterCommand
}

internal enum class ReadAloudDrawerParameterIssue {
    SESSION_CHANGED, NO_ACTIVE_SESSION, UNSUPPORTED_MODE, SPEED_RANGE, MINUTES_RANGE, CHAPTERS_RANGE,
}

/** 平台二次校验仍使用相同错误种类，并可带回最新上限；文案留在 UI 层。 */
internal class ReadAloudDrawerParameterRejected(
    val issue: ReadAloudDrawerParameterIssue,
    val snapshot: ReadAloudDrawerParameterSnapshot? = null,
) : IllegalStateException(issue.name)

internal data class ReadAloudDrawerParameterHostState(
    val sessionKey: String = "",
    val snapshot: ReadAloudDrawerParameterSnapshot? = null,
    val submitting: Boolean = false,
    val error: String? = null,
    val issue: ReadAloudDrawerParameterIssue? = null,
)

/**
 * 参数宿主的可测提交边界。每次写前重新读取目标，章节/定时刷新不改变草稿会话。
 *
 * 平台读写由 Fragment 注入；这里不依赖 Context、偏好、实体或播放服务。
 * read/write 的取消直接抛给调用生命周期，失败保留页面并解除忙态。
 * Fragment 在主线程串行调用；跨挂起点以 invalidation 拒绝失效结果。
 */
internal class ReadAloudDrawerParameterHost(
    private val read: suspend () -> ReadAloudDrawerParameterSnapshot?,
    private val write: suspend (ReadAloudDrawerParameterCommand, ReadAloudDrawerParameterSnapshot) -> Unit,
) {
    private data class Identity(val bookUrl: String, val engineKey: String, val owner: String?, val running: Boolean)
    private val namespace = UUID.randomUUID().toString()
    private var generation = 0L
    private var identity: Identity? = null
    private var invalidation = 0L
    private var submissionActive = false
    private val mutableState = MutableStateFlow(ReadAloudDrawerParameterHostState())
    val state = mutableState.asStateFlow()

    fun invalidate() {
        invalidation++
        generation++
        identity = null
        // 失效身份不能把尚未结束的 suspend write 当成已经完成。
        mutableState.value = ReadAloudDrawerParameterHostState(submitting = submissionActive)
    }

    suspend fun refresh() {
        if (submissionActive) return
        val version = invalidation
        try {
            val fresh = read()
            currentCoroutineContext().ensureActive()
            if (version == invalidation && !submissionActive) accept(fresh)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            logFailure("refresh", error)
            if (version == invalidation) mutableState.value = state.value.copy(error = error.displayMessage())
        }
    }

    /** [sessionKey] 来自发起回调的那一帧，而不是在点击时重新取宿主的最新 key。 */
    suspend fun submit(sessionKey: String, command: ReadAloudDrawerParameterCommand): Boolean {
        if (submissionActive) return false
        if (sessionKey.isEmpty()) return reject(ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION)
        if (sessionKey != state.value.sessionKey) return reject(ReadAloudDrawerParameterIssue.SESSION_CHANGED)
        val version = invalidation
        submissionActive = true
        mutableState.value = state.value.copy(submitting = true, error = null, issue = null)
        try {
            val fresh = read()
            currentCoroutineContext().ensureActive()
            if (version != invalidation) return false
            accept(fresh)
            if (fresh == null) return reject(ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION)
            if (sessionKey != state.value.sessionKey) return reject(ReadAloudDrawerParameterIssue.SESSION_CHANGED)
            if (!fresh.controlsTarget) return reject(ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION)
            validationIssue(command, fresh)?.let { return reject(it) }
            currentCoroutineContext().ensureActive()
            write(command, fresh)
            currentCoroutineContext().ensureActive()
            return version == invalidation
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (rejected: ReadAloudDrawerParameterRejected) {
            if (version == invalidation) {
                rejected.snapshot?.let(::accept)
                reject(rejected.issue)
            }
            return false
        } catch (error: Exception) {
            logFailure("submit:${command.javaClass.simpleName}", error)
            if (version == invalidation) mutableState.value = state.value.copy(error = error.displayMessage(), issue = null)
            return false
        } finally {
            submissionActive = false
            mutableState.value = state.value.copy(submitting = false)
        }
    }

    private fun reject(issue: ReadAloudDrawerParameterIssue): Boolean {
        mutableState.value = state.value.copy(issue = issue, error = null)
        return false
    }

    private fun accept(snapshot: ReadAloudDrawerParameterSnapshot?) {
        val next = snapshot?.let {
            Identity(it.bookUrl, it.engineKey, if (it.serviceRunning) it.activeBookUrl else it.readerBookUrl, it.serviceRunning)
        }
        if (next != identity) {
            identity = next
            generation++
        }
        mutableState.value = state.value.copy(
            sessionKey = if (snapshot == null) "" else "$namespace:$generation:${snapshot.bookUrl}:${snapshot.engineKey}",
            snapshot = snapshot,
        )
    }

    private fun validationIssue(
        command: ReadAloudDrawerParameterCommand,
        snapshot: ReadAloudDrawerParameterSnapshot,
    ): ReadAloudDrawerParameterIssue? = when (command) {
        is ReadAloudDrawerParameterCommand.Mode ->
            ReadAloudDrawerParameterIssue.UNSUPPORTED_MODE.takeIf { command.multiVoice && !snapshot.multiVoiceSupported }
        is ReadAloudDrawerParameterCommand.Speed ->
            ReadAloudDrawerParameterIssue.SPEED_RANGE.takeIf { command.progress !in 0..ReadAloudParameterRules.MAX_SPEED_PROGRESS }
        is ReadAloudDrawerParameterCommand.Minutes -> when {
            !snapshot.serviceRunning -> ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION
            command.value !in 0..ReadAloudParameterRules.MAX_MINUTES -> ReadAloudDrawerParameterIssue.MINUTES_RANGE
            else -> null
        }
        is ReadAloudDrawerParameterCommand.Chapters -> when {
            !snapshot.serviceRunning -> ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION
            command.value !in 0..ReadAloudParameterRules.remainingChapters(snapshot.chapterIndex, snapshot.chapterCount) ->
                ReadAloudDrawerParameterIssue.CHAPTERS_RANGE
            else -> null
        }
        is ReadAloudDrawerParameterCommand.DefaultTimer ->
            ReadAloudDrawerParameterIssue.MINUTES_RANGE.takeIf { command.value !in 0..ReadAloudParameterRules.MAX_MINUTES }
    }

    private fun logFailure(operation: String, error: Exception) {
        logger.log(Level.WARNING, "operation=$operation parameter host failed", error)
    }

    private fun Throwable.displayMessage() = localizedMessage ?: javaClass.simpleName

    private companion object {
        val logger: Logger = Logger.getLogger("AppTag.ReadAloudDrawerParameterHost")
    }
}
