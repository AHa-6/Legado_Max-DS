package io.legado.app.help

import android.content.SharedPreferences
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.model.AudioPlay
import io.legado.app.model.ReadBook
import io.legado.app.model.ReadSessionRecorder
import io.legado.app.service.AudioPlayService
import io.legado.app.service.BaseReadAloudService
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import splitties.init.appCtx

/** Shared preference and session boundary used by both reading-record entry points. */
internal object ReadRecordTracking {
    val enabled: Flow<Boolean> = callbackFlow {
        val preferences = appCtx.defaultSharedPreferences
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == PreferKey.enableReadRecord) trySend(AppConfig.enableReadRecord)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        trySend(AppConfig.enableReadRecord)
        awaitClose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun setEnabled(enabled: Boolean) {
        if (enabled == AppConfig.enableReadRecord) return
        if (!enabled) {
            // Only active background playback needs a final tick while this screen is open.
            when {
                AudioPlayService.isRun && !AudioPlayService.pause -> AudioPlay.flushReadTime()
                BaseReadAloudService.isPlay() -> ReadBook.upReadTime()
            }
            // flush clears the old in-memory session before disabled ticks stop arriving.
            ReadSessionRecorder.flush()
        }
        AppConfig.enableReadRecord = enabled
        if (enabled) {
            // Do not start four stale book models: the reader lifecycle resumes the other modes.
            when {
                AudioPlayService.isRun && !AudioPlayService.pause -> AudioPlay.markReadStart()
                BaseReadAloudService.isPlay() -> ReadBook.markReadStart()
            }
        }
    }
}
