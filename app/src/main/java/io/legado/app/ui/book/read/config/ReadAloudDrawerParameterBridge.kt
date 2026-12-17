package io.legado.app.ui.book.read.config

import android.content.Context
import io.legado.app.data.entities.Book
import io.legado.app.domain.gateway.ReadAloudBookHint
import io.legado.app.domain.gateway.ReadAloudPlayerGateway
import io.legado.app.domain.gateway.TtsPickerCastGateway
import io.legado.app.domain.model.TtsPickerCastChange
import io.legado.app.domain.model.TtsPickerEngineKind
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.service.BaseReadAloudService
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first

/**
 * 统一抽屉与旧服务命令之间的薄桥。查询仍经已有 Gateway，不把 DAO/IO 移到 Entity。
 *
 * 所有命令只表达配置意图；暂停/续播由原服务处理，宿主不发送 play/resume。
 */
internal class ReadAloudDrawerParameterBridge(
    private val context: Context,
    private val playerGateway: ReadAloudPlayerGateway,
    private val castGateway: TtsPickerCastGateway,
    private val targetBook: () -> Book?,
    private val initialChapterIndex: () -> Int?,
) {
    suspend fun read(): ReadAloudDrawerParameterSnapshot? {
        val target = targetBook() ?: return null
        val session = playerGateway.loadSession(target.bookUrl, ReadAloudBookHint(
            target.bookUrl, target.name, target.author, target.origin,
        )) ?: return null
        val cast = castGateway.observeCast(target.bookUrl).first()
        currentCoroutineContext().ensureActive()
        val active = BaseReadAloudService.isActiveBook(target.bookUrl)
        val reader = ReadBook.book
        return ReadAloudDrawerParameterSnapshot(
            bookUrl = target.bookUrl,
            // 选择 key 防止浏览草稿混入；缓存 key 也捕获脚本覆盖升级。
            engineKey = cast.engineKey + "|" + session.engineKey,
            readerBookUrl = reader?.bookUrl,
            activeBookUrl = BaseReadAloudService.activeBookUrl,
            serviceRunning = BaseReadAloudService.isRun,
            paused = BaseReadAloudService.pause,
            chapterIndex = if (active) BaseReadAloudService.activeChapterIndex
                else initialChapterIndex() ?: reader?.takeIf { it.bookUrl == target.bookUrl }?.durChapterIndex
                    ?: target.durChapterIndex,
            chapterCount = if (active) minOf(session.chapterCount, BaseReadAloudService.activeChapterSize.coerceAtLeast(0))
                else session.chapterCount,
            multiVoice = cast.cast.enabled,
            multiVoiceSupported = cast.kind != TtsPickerEngineKind.SYSTEM,
            engineLabel = session.engineLabel,
            speedProgress = AppConfig.ttsSpeechRate,
            followsSystemSpeed = AppConfig.ttsFlowSys,
            timerMinutes = if (active) BaseReadAloudService.timeMinute else 0,
            timerChapters = if (active) BaseReadAloudService.chapterCount else 0,
            defaultTimerMinutes = AppConfig.ttsTimer,
        )
    }

    /** 第二次查询后才进入写边界；异步保存模式完成后再次确认服务仍是该目标。 */
    suspend fun write(command: ReadAloudDrawerParameterCommand, expected: ReadAloudDrawerParameterSnapshot) {
        val fresh = read() ?: throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION)
        if (!fresh.sameTarget(expected)) {
            throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.SESSION_CHANGED, fresh)
        }
        checkCurrentTarget(fresh)
        currentCoroutineContext().ensureActive()
        when (command) {
            is ReadAloudDrawerParameterCommand.Mode -> {
                if (command.multiVoice && !fresh.multiVoiceSupported) {
                    throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.UNSUPPORTED_MODE, fresh)
                }
                val updated = castGateway.changeCast(fresh.bookUrl, TtsPickerCastChange.Enabled(command.multiVoice))
                currentCoroutineContext().ensureActive()
                // 不在切书后把旧书的完成结果下发给新会话。
                val after = read()
                if (after?.sameTarget(fresh) == true && BaseReadAloudService.isActiveBook(fresh.bookUrl)) {
                    ReadAloud.setTtsCastMode(context, fresh.bookUrl, updated.enabled)
                }
            }
            is ReadAloudDrawerParameterCommand.Speed -> {
                if (command.progress !in 0..ReadAloudParameterRules.MAX_SPEED_PROGRESS) {
                    throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.SPEED_RANGE, fresh)
                }
                AppConfig.ttsFlowSys = command.followsSystem
                AppConfig.ttsSpeechRate = command.progress
                if (BaseReadAloudService.isActiveBook(fresh.bookUrl)) ReadAloud.upTtsSpeechRate(context)
            }
            is ReadAloudDrawerParameterCommand.Minutes -> {
                if (command.value !in 0..ReadAloudParameterRules.MAX_MINUTES) {
                    throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.MINUTES_RANGE, fresh)
                }
                checkActive(fresh)
                ReadAloud.setTimer(context, command.value)
            }
            is ReadAloudDrawerParameterCommand.Chapters -> {
                checkActive(fresh)
                val latest = fresh.copy(
                    chapterIndex = BaseReadAloudService.activeChapterIndex,
                    chapterCount = minOf(fresh.chapterCount, BaseReadAloudService.activeChapterSize.coerceAtLeast(0)),
                )
                val remaining = ReadAloudParameterRules.remainingChapters(latest.chapterIndex, latest.chapterCount)
                if (command.value !in 0..remaining) {
                    throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.CHAPTERS_RANGE, latest)
                }
                ReadAloud.setTimerByChapter(context, command.value)
            }
            is ReadAloudDrawerParameterCommand.DefaultTimer -> {
                if (command.value !in 0..ReadAloudParameterRules.MAX_MINUTES) {
                    throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.MINUTES_RANGE, fresh)
                }
                AppConfig.ttsTimer = command.value
            }
        }
    }

    private fun checkActive(snapshot: ReadAloudDrawerParameterSnapshot) {
        if (!BaseReadAloudService.isActiveBook(snapshot.bookUrl)) {
            throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.NO_ACTIVE_SESSION, snapshot)
        }
    }

    private fun checkCurrentTarget(snapshot: ReadAloudDrawerParameterSnapshot) {
        val running = BaseReadAloudService.isRun
        if (running != snapshot.serviceRunning ||
            (if (running) BaseReadAloudService.activeBookUrl else ReadBook.book?.bookUrl) != snapshot.bookUrl) {
            throw ReadAloudDrawerParameterRejected(ReadAloudDrawerParameterIssue.SESSION_CHANGED, snapshot)
        }
    }
}
