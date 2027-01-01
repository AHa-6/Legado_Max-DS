package io.legado.app.ui.book.read.config

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape

internal val ReadAloudConfigDefaults = linkedMapOf(
    "ignoreAudioFocus" to false,
    "pauseReadAloudWhilePhoneCalls" to false,
    "readAloudWakeLock" to false,
    "mediaButtonPerNext" to false,
    "readAloudByPage" to false,
    "streamReadAloudAudio" to false,
    "readAloudFloatingUi" to false,
    "ttsCacheKeySpeed" to true,
    "ttsCacheKeyVoice" to true,
    "ttsCacheAutoPreload" to false,
)

@Immutable
internal data class ReadAloudConfigState(
    val booleans: Map<String, Boolean> = ReadAloudConfigDefaults.toMap(),
    val preloadCount: Int = 3,
    val engineLabel: String = "",
    val engineLoading: Boolean = true,
    val bookName: String = "",
    val hasBook: Boolean = false,
)

internal class ReadAloudConfigActions(
    val onToggle: (String, Boolean) -> Unit,
    val onPreloadCount: (Int) -> Unit,
    val onEntry: (String) -> Unit,
    val onClose: () -> Unit,
)

private data class AloudToggle(val key: String, val title: Int, val summary: Int)
private val playbackToggles = listOf(
    AloudToggle("ignoreAudioFocus", R.string.ignore_audio_focus_title, R.string.ignore_audio_focus_summary),
    AloudToggle("pauseReadAloudWhilePhoneCalls", R.string.pause_read_aloud_while_phone_calls_title, R.string.pause_read_aloud_while_phone_calls_summary),
    AloudToggle("readAloudWakeLock", R.string.read_aloud_wake_lock, R.string.read_aloud_wake_lock_summary),
    AloudToggle("mediaButtonPerNext", R.string.pref_media_button_per_next, R.string.pref_media_button_per_next_summary),
    AloudToggle("readAloudByPage", R.string.read_aloud_by_page, R.string.read_aloud_by_page_summary),
    AloudToggle("streamReadAloudAudio", R.string.stream_read_aloud_audio, R.string.stream_read_aloud_audio_summary),
    AloudToggle("readAloudFloatingUi", R.string.read_aloud_floating_ui, R.string.read_aloud_floating_ui_summary),
)
private val cacheToggles = listOf(
    AloudToggle("ttsCacheKeySpeed", R.string.tts_cache_key_speed_title, R.string.tts_cache_key_speed_summary),
    AloudToggle("ttsCacheKeyVoice", R.string.tts_cache_key_voice_title, R.string.tts_cache_key_voice_summary),
    AloudToggle("ttsCacheAutoPreload", R.string.tts_cache_auto_preload_title, R.string.tts_cache_auto_preload_summary),
)

@Composable
internal fun ReadAloudConfigScreen(
    modifier: Modifier = Modifier,
    state: ReadAloudConfigState,
    actions: ReadAloudConfigActions,
) {
    val height = LocalConfiguration.current.screenHeightDp.dp * AppDimens.TTS_SETTINGS_HEIGHT_FRACTION
    Surface(modifier = modifier.fillMaxWidth(), shape = composePanelShape(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.heightIn(max = height)
            .navigationBarsPadding().padding(AppDimens.screenPadding)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.aloud_config), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = actions.onClose) { Text(stringResource(R.string.close)) }
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                item(key = "voices") {
                    ReadAloudConfigSectionTitle(title = stringResource(R.string.tts_settings_voice))
                    ReadAloudConfigEntry(title = stringResource(R.string.speak_engine),
                        summary = state.engineLabel, enabled = !state.engineLoading,
                        onClick = { actions.onEntry("appTtsEngine") })
                    ReadAloudConfigEntry(title = stringResource(R.string.tts_cast_title),
                        summary = state.bookName.ifBlank { stringResource(R.string.tts_cast_no_book) },
                        enabled = state.hasBook && !state.engineLoading,
                        onClick = { actions.onEntry("ttsCastConfig") })
                    ReadAloudConfigEntry(title = stringResource(R.string.sys_tts_config),
                        summary = stringResource(R.string.sys_tts_config_summary),
                        onClick = { actions.onEntry("sysTtsConfig") })
                }
                item(key = "playback") { ReadAloudConfigSectionTitle(title = stringResource(R.string.tts_settings_playback)) }
                items(playbackToggles, key = { it.key }) { option ->
                    ReadAloudConfigToggle(title = stringResource(option.title), summary = stringResource(option.summary),
                        checked = state.booleans[option.key] == true,
                        enabled = option.key != "pauseReadAloudWhilePhoneCalls" || state.booleans["ignoreAudioFocus"] == true,
                        onChange = { actions.onToggle(option.key, it) })
                }
                item(key = "cache") { ReadAloudConfigSectionTitle(title = stringResource(R.string.tts_cache_category)) }
                items(cacheToggles, key = { it.key }) { option ->
                    ReadAloudConfigToggle(title = stringResource(option.title), summary = stringResource(option.summary),
                        checked = state.booleans[option.key] == true,
                        onChange = { actions.onToggle(option.key, it) })
                }
                item(key = "ttsCachePreloadChapterCount") {
                    var count by remember(state.preloadCount) { mutableFloatStateOf(state.preloadCount.toFloat()) }
                    val canAdjust = state.booleans["ttsCacheAutoPreload"] == true
                    val label = stringResource(R.string.tts_cache_preload_count_title)
                    Column(Modifier.padding(horizontal = AppDimens.panelRowHorizontalPadding)) {
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        ReadAloudStepValue(
                            label = label,
                            valueLabel = stringResource(R.string.tts_settings_preload_count, count.roundToInt()),
                            value = count.roundToInt(),
                            range = 1..20,
                            enabled = canAdjust,
                            onChange = { count = it.toFloat(); actions.onPreloadCount(it) },
                        )
                        Slider(value = count, onValueChange = { count = it }, valueRange = 1f..20f, steps = 18,
                            enabled = canAdjust,
                            onValueChangeFinished = { actions.onPreloadCount(count.roundToInt()) },
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget))
                    }
                }
            }
        }
    }
}
