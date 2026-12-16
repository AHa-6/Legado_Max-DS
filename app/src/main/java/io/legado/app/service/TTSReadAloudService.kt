package io.legado.app.service

import android.app.PendingIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.MediaHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.dialogs.SelectItem
import io.legado.app.model.ReadAloud
import io.legado.app.model.ReadBook
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * 本地朗读
 */
class TTSReadAloudService : BaseReadAloudService(), TextToSpeech.OnInitListener {

    private var textToSpeech: TextToSpeech? = null
    private var ttsInitFinish = false
    private var ttsInitGeneration = 0L
    private val ttsUtteranceListener = TTSUtteranceListener()
    private var speakJob: Coroutine<*>? = null
    @Volatile
    private var utteranceGeneration = 0L
    private val TAG = "TTSReadAloudService"

    override fun onCreate() {
        super.onCreate()
        kotlin.runCatching {
            initTts()
        }.onFailure {
            AppLog.put("${getString(R.string.tts_init_failed)}\n$it", it, true)
        }
    }

    override fun onDestroy() {
        clearTTS()
        super.onDestroy()
    }

    @Synchronized
    private fun initTts() {
        ttsInitFinish = false
        val generation = ++ttsInitGeneration
        val listener = TextToSpeech.OnInitListener { status ->
            // 始终排队到 Main，避免构造期间回调早于 textToSpeech 赋值。
            lifecycleScope.launch(Main) {
                if (generation == ttsInitGeneration) onInit(status)
            }
        }
        val engine = GSON.fromJsonObject<SelectItem<String>>(ReadAloud.ttsEngine).getOrNull()?.value
        LogUtils.d(TAG, "initTts engine:$engine")
        textToSpeech = if (engine.isNullOrBlank()) {
            TextToSpeech(this, listener)
        } else {
            TextToSpeech(this, listener, engine)
        }
        upSpeechRate()
    }

    @Synchronized
    fun clearTTS() {
        ttsInitGeneration++
        playStop()
        textToSpeech?.runCatching {
            shutdown()
        }
        textToSpeech = null
        ttsInitFinish = false
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.let {
                it.setOnUtteranceProgressListener(ttsUtteranceListener)
                ttsInitFinish = true
                if (!pause) play()
            }
        } else {
            toastOnUi(R.string.tts_init_failed)
        }
    }

    @Synchronized
    override fun play() {
        if (!ttsInitFinish) return
        playStop()
        if (!requestFocus()) return
        if (contentList.isEmpty()) {
            AppLog.putDebug("朗读列表为空")
            ReadBook.readAloud()
            return
        }
        super.play()
        MediaHelp.playSilentSound(this@TTSReadAloudService)
        val generation = utteranceGeneration
        val contents = contentList
        val startIndex = nowSpeak
        val startOffset = paragraphStartPos
        // Queue submission and progress callbacks share Main; yield between paragraphs so
        // pause/seek can cancel even a large chapter before the whole queue is submitted.
        speakJob = execute(context = Main) {
            val tts = textToSpeech ?: throw NoStackTraceException("tts is null")
            var isAddedText = false
            for (i in startIndex until contents.size) {
                ensureActive()
                if (generation != utteranceGeneration) return@execute
                var text = contents[i]
                if (startOffset > 0 && i == startIndex) {
                    text = text.drop(startOffset)
                }
                if (text.isEmpty() || text.matches(AppPattern.notReadAloudRegex)) {
                    continue
                }
                val result = tts.speak(
                    text,
                    if (isAddedText) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH,
                    null,
                    "$generation:$i",
                )
                if (generation != utteranceGeneration || pause) return@execute
                if (result == TextToSpeech.ERROR) {
                    pauseAfterTtsError("queue submission failed index:$i")
                    return@execute
                }
                isAddedText = true
                yield()
            }
            LogUtils.d(TAG, "朗读内容添加完成")
            if (!isAddedText) {
                delay(1000)
                ensureActive()
                if (generation == utteranceGeneration) nextChapter()
            }
        }.onError {
            if (generation == utteranceGeneration && isRun && !pause) {
                pauseAfterTtsError("queue submission failed", it)
            }
        }
    }

    @Synchronized
    override fun playStop() {
        // Invalidate before stop(): some engines deliver onDone/onError after stop returns.
        utteranceGeneration++
        speakJob?.cancel()
        speakJob = null
        textToSpeech?.runCatching {
            stop()
        }
    }

    /**
     * 更新朗读速度
     */
    override fun upSpeechRate(reset: Boolean) {
        if (AppConfig.ttsFlowSys) {
            if (reset) {
                clearTTS()
                initTts()
            }
        } else {
            val speechRate = (AppConfig.ttsSpeechRate + 5) / 10f
            textToSpeech?.setSpeechRate(speechRate)
        }
    }

    /**
     * 暂停朗读
     */
    override fun pauseReadAloud(abandonFocus: Boolean) {
        super.pauseReadAloud(abandonFocus)
        playStop()
    }

    /**
     * 恢复朗读
     */
    override fun resumeReadAloud() {
        super.resumeReadAloud()
        play()
    }

    private fun pauseAfterTtsError(reason: String, error: Throwable? = null) {
        pauseReadAloud()
        AppLog.put("${getString(R.string.tts_playback_failed)}\n$reason", error)
        toastOnUi(R.string.tts_playback_failed)
    }

    /** Ignore old, duplicate and invalid callbacks before touching the current chapter. */
    private fun dispatchUtterance(utteranceId: String?, block: () -> Unit) {
        val parts = utteranceId?.split(':', limit = 2) ?: return
        val generation = parts.getOrNull(0)?.toLongOrNull() ?: return
        val index = parts.getOrNull(1)?.toIntOrNull() ?: return
        lifecycleScope.launch(Main.immediate) {
            synchronized(this@TTSReadAloudService) {
                if (generation != utteranceGeneration || !isRun || pause ||
                    index !in contentList.indices || index < nowSpeak
                ) return@synchronized
                // Only text never submitted to TTS may be skipped without a completion callback.
                if (!TtsUtteranceDispatch.canAdvanceOverSkippedUtterances(
                        contentList, nowSpeak, paragraphStartPos, index,
                    )
                ) {
                    pauseAfterTtsError("out of order callback index:$index current:$nowSpeak")
                    return@synchronized
                }
                while (nowSpeak < index) {
                    readAloudNumber += contentList[nowSpeak].length + 1 - paragraphStartPos
                    paragraphStartPos = 0
                    nowSpeak++
                }
                block()
            }
        }
    }

    /**
     * 朗读监听
     */
    private inner class TTSUtteranceListener : UtteranceProgressListener() {

        private val TAG = "TTSUtteranceListener"

        override fun onStart(s: String) {
            dispatchUtterance(s) {
                LogUtils.d(TAG, "onStart nowSpeak:$nowSpeak utteranceId:$s")
                updateProgress(0)
            }
        }

        override fun onDone(s: String) {
            dispatchUtterance(s) {
                LogUtils.d(TAG, "onDone utteranceId:$s")
                nextParagraph()
            }
        }

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            super.onRangeStart(utteranceId, start, end, frame)
            dispatchUtterance(utteranceId) {
                val remaining = (contentList[nowSpeak].length - paragraphStartPos).coerceAtLeast(0)
                updateProgress(start.coerceIn(0, remaining))
            }
        }

        private fun updateProgress(offset: Int) {
            textChapter?.let {
                val position = readAloudNumber + offset + 1
                while (pageIndex + 1 < it.pageSize && position > it.getReadLength(pageIndex + 1)) {
                    pageIndex++
                    ReadBook.moveToNextPage()
                }
                upTtsProgress(position)
            }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            dispatchUtterance(utteranceId) {
                LogUtils.d(TAG, "onError utteranceId:$utteranceId errorCode:$errorCode")
                pauseAfterTtsError("engine error code:$errorCode")
            }
        }

        private fun nextParagraph() {
            do {
                readAloudNumber += contentList[nowSpeak].length + 1 - paragraphStartPos
                paragraphStartPos = 0
                nowSpeak++
                if (nowSpeak >= contentList.size) {
                    nextChapter()
                    return
                }
            } while (contentList[nowSpeak].matches(AppPattern.notReadAloudRegex))
            updateProgress(0)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(s: String) {
            onError(s, TextToSpeech.ERROR)
        }
    }

    override fun aloudServicePendingIntent(actionStr: String): PendingIntent? {
        return servicePendingIntent<TTSReadAloudService>(actionStr)
    }
}