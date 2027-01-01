package io.legado.app.model

import android.content.Context
import android.content.Intent
import android.os.Bundle
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.entities.HttpTTS
import io.legado.app.help.book.isAudio
import io.legado.app.help.config.AppConfig
import io.legado.app.help.tts.TtsEngineStore
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.service.BaseReadAloudService
import io.legado.app.service.AudioPlayService
import io.legado.app.model.AudioPlay
import io.legado.app.service.HttpReadAloudService
import io.legado.app.service.ReadAloudProgress
import io.legado.app.service.TTSReadAloudService
import io.legado.app.utils.LogUtils
import io.legado.app.utils.StringUtils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.postEvent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.toastOnUi
import splitties.init.appCtx

object ReadAloud {
    val ttsEngine get() = ReadBook.book?.getTtsEngine() ?: AppConfig.ttsEngine
    var httpTTS: HttpTTS? = null
    private var aloudClass: Class<*> = getReadAloudClass()

    /**
     * 获取朗读服务�?
     * @return 服务�?
     */
    private fun getReadAloudClass(): Class<*> {
        httpTTS = null
        val selectedBook = ReadBook.book
        val usesBuiltin = selectedBook?.let { TtsCacheParams.kind(it) == TtsCacheParams.Kind.BUILTIN }
            ?: TtsEngineStore.isBuiltinEnabled()
        if (usesBuiltin) return HttpReadAloudService::class.java
        // 用户导入的脚本引擎同样走 HttpReadAloudService：那边有 ExoPlayer、
        // 有内置脚本的合成分支，只需要换「用哪个脚本」，不必另起一个服务。
        // 这条判断必须写在数字 id 之前 —— `script:xxx` 不是数字，会被漏到最后当成系统 TTS。
        if (selectedBook?.let { TtsCacheParams.kind(it) == TtsCacheParams.Kind.SCRIPT } == true ||
            TtsCacheParams.scriptEngineId(ttsEngine) != null
        ) {
            return HttpReadAloudService::class.java
        }
        val ttsEngine = ttsEngine
        if (ttsEngine.isNullOrBlank()) {
            return TTSReadAloudService::class.java
        }
        if (StringUtils.isNumeric(ttsEngine)) {
            httpTTS = ttsEngine.toLongOrNull()?.let { appDb.httpTTSDao.get(it) }
            if (httpTTS != null) {
                return HttpReadAloudService::class.java
            }
        }
        return TTSReadAloudService::class.java
    }

    /**
     * 更新朗读服务�?
     */
    fun upReadAloudClass() {
        stop(appCtx)
        aloudClass = getReadAloudClass()
    }

    /**
     * 播放朗读
     * @param context 上下�?
     * @param play 是否播放
     * @param pageIndex 页面索引
     * @param startPos 起始位置
     */
    fun play(
        context: Context,
        play: Boolean = true,
        pageIndex: Int = ReadBook.durPageIndex,
        startPos: Int = 0
    ) {
        // 首次进入或修改引擎后重新解析，不能沿用 object 初始化时的系统TTS路由。
        if (!BaseReadAloudService.isRun) aloudClass = getReadAloudClass()
        val intent = Intent(context, aloudClass)
        intent.action = IntentAction.play
        intent.putExtra("play", play)
        intent.putExtra("pageIndex", pageIndex)
        intent.putExtra("startPos", startPos)
        LogUtils.d("ReadAloud", intent.toString())
        try {
            context.startForegroundServiceCompat(intent)
        } catch (e: Exception) {
            val msg = "启动朗读服务出错\n${e.localizedMessage}"
            AppLog.put(msg, e)
            context.toastOnUi(msg)
        }
    }

    /**
     * 通过EventBus播放朗读
     * @param play 是否播放
     * @param pageIndex 页面索引
     * @param startPos 起始位置
     */
    fun playByEventBus(
        play: Boolean = true,
        pageIndex: Int = ReadBook.durPageIndex,
        startPos: Int = 0
    ) {
        val bundle = Bundle().apply {
            putBoolean("play", play)
            putInt("pageIndex", pageIndex)
            putInt("startPos", startPos)
        }
        postEvent(EventBus.READ_ALOUD_PLAY, bundle)
    }

    /**
     * 暂停朗读
     * @param context 上下�?
     */
    fun pause(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.pause
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 恢复朗读
     * @param context 上下�?
     */
    fun resume(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.resume
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 通知正在运行的朗读服务切换「单一音色 / 多角色」模式。
     *
     * 与其它控制指令（pause/resume）同一套通道：只发给服务，由服务决定
     * 「能不能立刻换、换完是否续播」。这里不做任何状态判断 ——
     * 面板只负责表达用户意图，真正的可行性（有没有在播、是不是同一本书、
     * 当前引擎支不支持分角色）都在服务侧判定，避免两处各写一半规则。
     *
     * @param bookUrl 目标书的 bookUrl。服务只在它等于当前会话书时才动手，
     *   防止在 A 书的朗读过程中被 B 书的面板误切。
     * @param enabled true = 多角色，false = 单一音色
     */
    fun setTtsCastMode(context: Context, bookUrl: String, enabled: Boolean) {
        if (!BaseReadAloudService.isRun) return
        val intent = Intent(context, aloudClass)
        intent.action = IntentAction.setTtsCastMode
        intent.putExtra("bookUrl", bookUrl)
        intent.putExtra("enabled", enabled)
        context.startForegroundServiceCompat(intent)
    }

    /**
     * 停止朗读
     * @param context 上下�?
     */
    fun stop(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.stop
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 上一�?
     * @param context 上下�?
     */
    fun prevParagraph(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.prevParagraph
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 下一�?
     * @param context 上下�?
     */
    fun nextParagraph(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.nextParagraph
            context.startForegroundServiceCompat(intent)
        }
    }

    fun prevChapter(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.prev
            context.startForegroundServiceCompat(intent)
        }
    }
    fun nextChapter(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.next
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 从听书正文页明确选中的朗读单元开始；普通浏览与恢复跟随不调用此方法。
     *
     * @return 是否已将定位请求发送给同一本书的活动朗读服务。
     */
    fun startFromLocation(
        context: Context,
        bookUrl: String,
        chapterIndex: Int,
        paragraphIndex: Int,
    ): Boolean {
        if (!BaseReadAloudService.isActiveBook(bookUrl) ||
            chapterIndex !in 0 until BaseReadAloudService.activeChapterSize || paragraphIndex < 0
        ) return false
        val intent = Intent(context, aloudClass).apply {
            action = IntentAction.seekReadAloudLocation
            putExtra("bookUrl", bookUrl)
            putExtra("chapterIndex", chapterIndex)
            putExtra("position", paragraphIndex)
        }
        context.startForegroundServiceCompat(intent)
        return true
    }

    /**
     * 拖动朗读进度条跳转。
     *
     * 引擎是位置权威，UI 只下发「跳到第几段」的意图；跳到哪一页、从哪个字符开始
     * 由引擎按自己的段落映射换算，避免 UI 侧再算一次位置而对不齐。
     *
     * @param chapterIndex 目标章节下标，必须与引擎当前朗读章节一致，否则忽略（防陈旧拖动）
     * @param position 目标朗读单元下标（PARAGRAPH）
     * @param syncView 是否为用户显式传送（拖动进度条 / 上下章）。true 时显示侧会把视角对齐到新位置
     */
    fun seekToProgress(
        context: Context,
        chapterIndex: Int,
        position: Int,
        syncView: Boolean = false,
    ) {
        // 有声书是 TIME 形态：position 是毫秒，直接交给播放器 seek。
        // 章节对不上说明是陈旧拖动（已切章），忽略即可，不做静默跳章。
        if (selectedProgressKind() == ReadAloudProgress.Kind.TIME) {
            if (!AudioPlayService.isRun) return
            if (AudioPlayService.isRun && chapterIndex != AudioPlay.durChapterIndex) return
            AudioPlay.adjustProgress(position)
            return
        }
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.seekReadAloudProgress
            intent.putExtra("chapterIndex", chapterIndex)
            intent.putExtra("position", position)
            intent.putExtra("syncView", syncView)
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 当前引擎形态下的进度快照。
     *
     * 运行中的服务是权威来源；刚切引擎/刚停止时快照已被清空，
     * 此时用共享的文本位置回退，保证面板不会因为「刚停止」而空白。
     */
    fun progressForSelectedEngine(): ReadAloudProgress? {
        BaseReadAloudService.readAloudProgress
            ?.takeIf {
                BaseReadAloudService.isActiveBook(ReadBook.book?.bookUrl) &&
                    isProgressForSelectedEngine(it)
            }
            ?.let { return it }
        val book = ReadBook.book ?: return null
        val chapter = ReadBook.curTextChapter ?: return null
        if (book.isAudio) {
            AudioPlayService.audioProgress?.let { return it }
            val total = chapter.chapter.end
                ?.takeIf { it > 0L && it <= Int.MAX_VALUE }
                ?.toInt()
                ?: return null
            val position = book.durChapterPos.coerceIn(0, total)
            return ReadAloudProgress(
                chapterIndex = chapter.chapter.index,
                position = position,
                total = total,
                kind = ReadAloudProgress.Kind.TIME,
            )
        }
        val readAloudByPage = appCtx.getPrefBoolean(PreferKey.readAloudByPage)
        val paragraphs = chapter.getParagraphs(readAloudByPage)
        if (paragraphs.isEmpty()) return null
        val chapterPosition = book.durChapterPos
        val position = paragraphs.indexOfLast { chapterPosition >= it.chapterPosition }
            .coerceAtLeast(0)
        val characterTotal = chapter.getContent().length
        return ReadAloudProgress(
            chapterIndex = chapter.chapter.index,
            position = position.coerceIn(0, paragraphs.lastIndex),
            total = paragraphs.size,
            kind = ReadAloudProgress.Kind.PARAGRAPH,
            characterPosition = chapterPosition.coerceIn(0, characterTotal),
            characterTotal = characterTotal,
        )
    }

    /** 该进度是否属于当前所选引擎的形态（避免书源音频进度污染文本朗读面板）。 */
    fun isProgressForSelectedEngine(progress: ReadAloudProgress): Boolean {
        return progress.kind == selectedProgressKind()
    }

    /** 当前所选引擎对应的进度形态。有声书用时间条，其余用段落条。 */
    fun selectedProgressKind(): ReadAloudProgress.Kind {
        return if (ReadBook.book?.isAudio == true) {
            ReadAloudProgress.Kind.TIME
        } else {
            ReadAloudProgress.Kind.PARAGRAPH
        }
    }


    /**
     * 更新TTS语�?
     * @param context 上下�?
     */
    fun upTtsSpeechRate(context: Context) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.upTtsSpeechRate
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 设置定时器
     * @param context 上下文
     * @param minute 分钟数
     */
    fun setTimer(context: Context, minute: Int) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.setTimer
            intent.putExtra("minute", minute)
            context.startForegroundServiceCompat(intent)
        }
    }

    /**
     * 设置章节定时器
     * @param context 上下文
     * @param chapter 章节数
     */
    fun setTimerByChapter(context: Context, chapter: Int) {
        if (BaseReadAloudService.isRun) {
            val intent = Intent(context, aloudClass)
            intent.action = IntentAction.setTimerByChapter
            intent.putExtra("chapter", chapter)
            context.startForegroundServiceCompat(intent)
        }
    }

}