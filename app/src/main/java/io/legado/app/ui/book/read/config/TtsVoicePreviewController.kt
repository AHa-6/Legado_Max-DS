package io.legado.app.ui.book.read.config

import android.content.Context
import android.media.AudioManager
import androidx.media.AudioAttributesCompat
import androidx.media.AudioFocusRequestCompat
import androidx.media.AudioManagerCompat
import io.legado.app.model.ReadAloud
import io.legado.app.service.BaseReadAloudService
import kotlinx.coroutines.ensureActive
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.legado.app.R
import io.legado.app.help.tts.TtsCacheParams
import io.legado.app.help.tts.TtsEngineSetting
import io.legado.app.help.tts.TtsScriptEngineClient
import io.legado.app.help.tts.TtsSynthesisParams
import io.legado.app.help.tts.TtsVoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 音色试听状态。
 *
 * IDLE / LOADING / PLAYING 三态够用：界面只需要知道「能不能再点」「要不要转圈」
 * 「现在是不是在响」，不需要更细的缓冲/解码阶段。
 */
internal enum class VoicePreviewState { IDLE, LOADING, PLAYING }

/** 试听目标：刻意包含 [key]，界面用它判断高亮的是哪一张卡片。 */
internal data class VoicePreviewStatus(val key: String?, val state: VoicePreviewState, val error: String? = null)

/**
 * 单窗口音色试听：按引擎与音色取消过期请求，暂停正文朗读并申请临时音频焦点。
 *
 * MediaPlayer 仅在主线程操作；关闭页面、失焦、出错和播放完成都会释放播放器与临时文件。
 * 试听结束后由用户决定是否恢复正文，避免覆盖用户在试听期间的暂停操作。
 */
internal class TtsVoicePreviewController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onStatusChanged: (VoicePreviewStatus) -> Unit,
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var hasAudioFocus = false
    private val focusRequest = AudioFocusRequestCompat.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributesCompat.Builder()
            .setUsage(AudioAttributesCompat.USAGE_MEDIA)
            .setContentType(AudioAttributesCompat.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener({ change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) stopActive()
        }, mainHandler)
        .build()
    private var job: Job? = null
    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private var requestToken = 0
    private var activeKey: String? = null
    private var state = VoicePreviewState.IDLE
    private var lastAcceptedKey: String? = null
    private var lastAcceptedAt = Long.MIN_VALUE

    /**
     * 试听一个音色。返回 true 表示请求已被接受（可能是开始合成，也可能是停止当前播放）。
     *
     * @param text 试听文本。留空时用引擎脚本的 `sample_text`，再退化到通用示例句
     */
    fun preview(
        engine: TtsEngineSetting,
        voice: TtsVoice?,
        text: String? = null,
    ): Boolean {
        val key = keyOf(engine, voice)
        val now = SystemClock.elapsedRealtime()
        if (key == lastAcceptedKey && now - lastAcceptedAt < DEBOUNCE_MS) return false
        lastAcceptedKey = key
        lastAcceptedAt = now
        // 再次点同一张卡片：停掉它（NG 同行为），用户靠它止血
        if (activeKey == key && state != VoicePreviewState.IDLE) {
            stopActive()
            return true
        }
        stopActive(notify = false)
        activeKey = key
        updateState(VoicePreviewState.LOADING)
        val token = ++requestToken
        val sample = text?.takeIf { it.isNotBlank() }
            ?: voice?.sampleText?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PREVIEW_TEXT
        job = scope.launch {
            var pendingFile: File? = null
            try {
                val file = withContext(Dispatchers.IO) {
                    synthesizeToCache(engine, voice, sample).also { pendingFile = it }
                }
                if (token != requestToken || activeKey != key) {
                    file.delete()
                    return@launch
                }
                pendingFile = file
                audioFile = file
                startPlayback(file, key, token)
            } catch (cancel: CancellationException) {
                // 切音色 / 离开页面会主动取消，不需要提示；
                // 但已经落盘的临时音频要在这里删掉，否则缓存目录会攒下几 MB 碎片
                pendingFile?.delete()
                throw cancel
            } catch (error: Exception) {
                pendingFile?.delete()
                if (token == requestToken && activeKey == key) {
                    finish(key)
                    context.showPreviewError(error)
                }
            }
        }
        return true
    }

    /** 切换面板时停止试听，窗口仍可继续接受后续试听请求。 */
    fun stop() { stopActive() }

    /** 页面销毁时调用：取消在途请求、释放播放器、删掉临时文件。 */
    fun release() {
        stopActive(notify = false)
        mainHandler.removeCallbacksAndMessages(null)
    }

    /**
     * 合成到缓存文件。
     *
     * 落文件而不是拿 InputStream 直接播：`MediaPlayer.setDataSource` 需要可 seek 的源，
     * 网络流会让某些引擎（尤其返回 chunked 的）播放失败；而且临时文件能复用播放器的
     * 时长/结束回调，不必自己数字节。
     */
    private suspend fun synthesizeToCache(
        engine: TtsEngineSetting,
        voice: TtsVoice?,
        text: String,
    ): File {
        val params = TtsSynthesisParams(
            // 语速跟随用户设置，但必须走与播放器同一条换算：
            // speechRatePlay 是「档位 - 5」的量纲（默认档 5 → 10，即 1×），
            // 直接塞进 0~100 的 params.speed 会变成 0.1× 的极慢语速。
            // builtinSynthesisParams 内部做 (speed-5)*10 / speed*5 的两段换算，与预缓存完全一致。
            speed = TtsCacheParams.builtinSynthesisParams().speed,
            volume = 50,
            pitch = 50,
        )
        val (stream, _) = TtsScriptEngineClient.synthesize(
            engine = engine,
            text = text,
            voice = voice,
            params = params,
        )
        val file = File.createTempFile("tts_preview_", ".audio", context.cacheDir)
        try {
            stream.use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            check(file.length() > 0L) { context.getString(R.string.tts_preview_empty_audio) }
        } catch (error: Exception) {
            file.delete()
            throw error
        }
        return file
    }

    private fun startPlayback(file: File, key: String, token: Int) {
        // 显式暂停也覆盖“忽略音频焦点”的朗读设置，试听与正文不会同时播放。
        if (BaseReadAloudService.isPlay()) ReadAloud.pause(context)
        check(AudioManagerCompat.requestAudioFocus(audioManager, focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            context.getString(R.string.tts_preview_focus_failed)
        }
        hasAudioFocus = true
        val mediaPlayer = MediaPlayer()
        player = mediaPlayer
        mediaPlayer.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        mediaPlayer.setOnPreparedListener {
            if (token != requestToken || activeKey != key) {
                finish(key)
                return@setOnPreparedListener
            }
            it.start()
            updateState(VoicePreviewState.PLAYING)
        }
        mediaPlayer.setOnCompletionListener { finish(key) }
        mediaPlayer.setOnErrorListener { _, what, extra ->
            if (token == requestToken && activeKey == key) {
                finish(key)
                context.showPreviewError(
                    IllegalStateException(
                        context.getString(R.string.tts_preview_play_failed, what, extra)
                    )
                )
            }
            true
        }
        runCatching {
            mediaPlayer.setDataSource(file.absolutePath)
            mediaPlayer.prepareAsync()
        }.onFailure { error ->
            finish(key)
            context.showPreviewError(error)
        }
    }

    /** 正常结束（播完 / 出错）：只在 key 仍是当前目标时收尾，避免误杀新请求。 */
    private fun finish(key: String) {
        if (activeKey != key) return
        stopActive()
    }

    /**
     * 清理当前试听。
     *
     * 用主线程 Handler 同步执行：`MediaPlayer.release()` 必须在主线程调用，
     * 而 [release] 可能从任意线程进来（组合销毁）。
     */
    private fun stopActive(notify: Boolean = true) {
        val stoppedKey = activeKey
        requestToken++
        job?.cancel()
        job = null
        val releaseBlock = {
            runCatching {
                player?.let {
                    if (it.isPlaying) it.stop()
                    it.reset()
                    it.release()
                }
            }
            player = null
            if (hasAudioFocus) {
                AudioManagerCompat.abandonAudioFocusRequest(audioManager, focusRequest)
                hasAudioFocus = false
            }
            audioFile?.let { file -> runCatching { file.delete() } }
            audioFile = null
            state = VoicePreviewState.IDLE
            if (notify && stoppedKey != null) {
                onStatusChanged(VoicePreviewStatus(stoppedKey, VoicePreviewState.IDLE))
            }
            activeKey = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) releaseBlock() else mainHandler.post(releaseBlock)
    }

    private fun updateState(next: VoicePreviewState) {
        if (state == next) return
        state = next
        onStatusChanged(VoicePreviewStatus(activeKey, next))
    }

    private fun Context.showPreviewError(error: Throwable) {
        // 走 AppLog 而不是 Toast：模型/网络错误在界面上已经用状态表达，
        // 再弹 Toast 会盖住引擎列表；错误详情留在应用日志里可查。
        onStatusChanged(VoicePreviewStatus(null, VoicePreviewState.IDLE,
            error.localizedMessage ?: error.javaClass.simpleName))
        io.legado.app.constant.AppLog.put(
            "AppTag.TtsVoicePreview: " + (error.localizedMessage ?: error.javaClass.simpleName),
            error,
        )
    }

    companion object {
        /** 同一张卡片重复点击的最小间隔 */
        private const val DEBOUNCE_MS = 600L

        /**
         * 通用试听文本。
         *
         * 刻意用一段有起伏的句子而不是"测试一二三"：音色的情绪、停顿、语气
         * 只有在中性叙述句上才听得出来，数字串听不出差别。
         */
        const val DEFAULT_PREVIEW_TEXT = "夜色渐深，风从窗缝里透进来，他合上书，轻轻叹了口气。"

        /**
         * 试听身份键。
         *
         * 必须包含引擎 id：同一个音色 id（例如 `zh-CN-XiaoxiaoNeural`）在不同引擎
         * （内置微软脚本 / 用户自建脚本）里是两套请求，高亮与停止都要分开。
         */
        fun keyOf(engine: TtsEngineSetting, voice: TtsVoice?): String =
            engine.id + "|" + (voice?.id ?: "default")
    }
}