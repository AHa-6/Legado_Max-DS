package io.legado.app.ui.book.read.config

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.data.entities.ai.AiModelRef
import io.legado.app.data.entities.ai.TtsCastConfig
import io.legado.app.data.entities.ai.TtsCastSpeaker
import io.legado.app.data.entities.ai.TtsSpeakerKind
import io.legado.app.help.ai.AiConfigStore
import io.legado.app.help.ai.TtsCastAnalyzer
import io.legado.app.help.ai.TtsCastStore
import io.legado.app.help.tts.TtsChapterUnits
import io.legado.app.ui.config.ai.AiSwitchRow
import io.legado.app.ui.config.ai.clickableText
import io.legado.app.ui.theme.pageCardContainerColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx

/**
 * 分角色朗读配置。
 *
 * ## 这一页回答的三个问题
 *
 * 1. 「这本书要用多角色吗」→ 顶部开关（[TtsCastConfig.enabled]）
 * 2. 「旁白/男/女/说不准的，各用什么声音」→ 四个兜底音色输入框
 * 3. 「这几个角色分别是谁、各用什么声音」→ 角色名册 + 逐角色音色
 *
 * ## 音色为什么是手填字符串而不是下拉选择
 *
 * 引擎音色在蝶书里没有统一的枚举：HTTP TTS 的 `speakVoice` 是用户自己在
 * 朗读规则 URL 里用 `{{speakVoice}}` 消费的任意字符串（有的服务是
 * `zh-CN-XiaoxiaoNeural`，有的是 `voice=3`），系统 TTS 则是
 * `TextToSpeech.getVoices()` 返回的 `Voice.name`。做成下拉就必须为每类引擎
 * 单独维护候选表，而多数自建 HTTP TTS 根本列不出来。
 *
 * 所以这里给出的是**自由文本 + 校验过的提示**：填什么就传什么，
 * 填错的表现是「这一句没声音/回落默认」，不会崩。
 *
 * ## 改完为什么不自动重建播放队列
 *
 * 播放单元是在 `HttpReadAloudService.downloadAndPlayAudios` 里一次性规划好的，
 * 已经进播放器的队列不会因为配置变化而重算，所以默认语义是「下一章生效」
 * （换章时自然重新规划）。
 *
 * 不在这里自动发 `upTtsSpeechRate` 的原因：音色输入框是逐字符写库的，每敲一个
 * 字符都触发一次重建，服务端会不停 cancel 掉整章下载任务再重来，播放直接卡死。
 * 想立刻听到效果，用户点「立即应用」那一行即可（[ApplyNowRow]）。
 *
 * @param book 正在朗读的书；配置按 `bookUrl` 存
 * @param chapterIndex 点「识别本章角色」时默认分析的章节下标
 * @param onApplyNow 让播放端重建队列（显式点击「立即应用」才触发）
 * @param onToast 需要一个 Activity 上下文才有意义的短提示（由宿主提供）
 */
@Composable
internal fun TtsCastConfigScreen(
    book: Book,
    chapterIndex: Int,
    onApplyNow: () -> Unit,
    onToast: (String) -> Unit,
) {
    // 与 AiConfigScreen 同一套做法：revision 只用来触发重组，数据始终从 store 现取，
    // 避免「界面状态」和「落盘状态」两处各自演化后不同步
    var revision by remember { mutableIntStateOf(0) }
    val config = remember(revision, book.bookUrl) { TtsCastStore.get(book.bookUrl) }
    val scope = rememberCoroutineScope()

    var analyzing by remember { mutableStateOf(false) }
    var expandedSpeaker by remember { mutableStateOf<String?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 必须给高度上限，不能交给父级：宿主弹窗是单窗口模式，窗口高度
            // 是 WRAP_CONTENT（否则 ADJUST_RESIZE 会被撑成整屏而失效），
            // 而 verticalScroll 在无界高度下会把全部内容铺开、不产生滚动，
            // 角色一多窗口就顶出屏幕。这里按屏高给个上限，超出部分内部滚动。
            .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.55f).dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AiSwitchRow(
            checked = config.enabled,
            onCheckedChange = { checked ->
                TtsCastStore.setEnabled(book.bookUrl, checked)
                revision++
            },
            title = stringResource(R.string.tts_cast_enable),
            summary = stringResource(R.string.tts_cast_enable_summary),
        )

        if (config.enabled) {
            CastSectionTitle(stringResource(R.string.tts_cast_fallback_section))
            CastCard {
                FallbackVoiceRow(
                    label = stringResource(R.string.tts_cast_kind_narrator),
                    hint = stringResource(R.string.tts_cast_voice_hint_narrator),
                    voiceId = config.narratorVoiceId,
                    onVoiceChange = {
                        TtsCastStore.setFallbackVoice(book.bookUrl, TtsSpeakerKind.NARRATOR, it)
                        revision++
                    },
                )
                FallbackVoiceRow(
                    label = stringResource(R.string.tts_cast_kind_male),
                    hint = stringResource(R.string.tts_cast_voice_hint_male),
                    voiceId = config.maleVoiceId,
                    onVoiceChange = {
                        TtsCastStore.setFallbackVoice(book.bookUrl, TtsSpeakerKind.MALE, it)
                        revision++
                    },
                )
                FallbackVoiceRow(
                    label = stringResource(R.string.tts_cast_kind_female),
                    hint = stringResource(R.string.tts_cast_voice_hint_female),
                    voiceId = config.femaleVoiceId,
                    onVoiceChange = {
                        TtsCastStore.setFallbackVoice(book.bookUrl, TtsSpeakerKind.FEMALE, it)
                        revision++
                    },
                )
                FallbackVoiceRow(
                    label = stringResource(R.string.tts_cast_kind_unknown),
                    hint = stringResource(R.string.tts_cast_voice_hint_unknown),
                    voiceId = config.unknownVoiceId,
                    onVoiceChange = {
                        TtsCastStore.setFallbackVoice(book.bookUrl, TtsSpeakerKind.UNKNOWN, it)
                        revision++
                    },
                    showDivider = false,
                )
            }

            CastSectionTitle(stringResource(R.string.tts_cast_speaker_section))
            CastCard {
                if (config.speakers.isEmpty()) {
                    Text(
                        text = stringResource(R.string.tts_cast_speaker_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                    )
                } else {
                    config.speakers.forEachIndexed { index, speaker ->
                        SpeakerRow(
                            speaker = speaker,
                            // 角色的实际生效音色：没单独配就显示兜底的那条，
                            // 否则用户会以为这个角色「没声音」
                            effectiveVoice = config.voiceFor(speaker),
                            usingFallback = speaker.usesFallbackVoice,
                            expanded = expandedSpeaker == speaker.name,
                            showDivider = index != config.speakers.lastIndex,
                            onToggleExpand = {
                                expandedSpeaker = if (expandedSpeaker == speaker.name) {
                                    null
                                } else {
                                    speaker.name
                                }
                            },
                            onVoiceChange = { voice ->
                                TtsCastStore.setSpeakerVoice(book.bookUrl, speaker.name, voice)
                                revision++
                            },
                            onKindChange = { kind ->
                                TtsCastStore.setSpeakerKind(book.bookUrl, speaker.name, kind)
                                revision++
                            },
                            onRemove = {
                                TtsCastStore.removeSpeaker(book.bookUrl, speaker.name)
                                if (expandedSpeaker == speaker.name) expandedSpeaker = null
                                revision++
                            },
                        )
                    }
                }
            }

            CastSectionTitle(stringResource(R.string.tts_cast_analyze_section))
            CastCard {
                AnalyzeRow(
                    analyzing = analyzing,
                    analyzedCount = config.analyzedChapters.size,
                    onAnalyze = { force ->
                        if (!analyzing) {
                            val ref = AiConfigStore.castingModel()
                            if (!ref.isConfigured) {
                                // 没配模型就别启动协程再失败：这里直接告诉用户去哪儿配
                                onToast(appCtx.getString(R.string.tts_cast_no_model))
                            } else {
                                analyzing = true
                                scope.launch {
                                    try {
                                        val result = analyzeCurrentChapter(book, chapterIndex, ref, force)
                                        onToast(describeResult(result))
                                        // 名册可能变了，无论如何都刷新一次
                                        expandedSpeaker = null
                                        revision++
                                    } finally {
                                        analyzing = false
                                    }
                                }
                            }
                        }
                    },
                )
                if (config.speakers.isNotEmpty()) {
                    ClearRow(onClick = { showClearConfirm = true })
                }
            }

            Text(
                text = stringResource(R.string.tts_cast_footer_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 4.dp),
            )

            CastSectionTitle(stringResource(R.string.tts_cast_apply_section))
            CastCard {
                ApplyNowRow(onClick = onApplyNow)
            }
        } else {
            // 没启用时把后续全部内容藏起来：一本没开多角色的书，
            // 让用户看见四排空音色框只会以为界面坏了
            Text(
                text = stringResource(R.string.tts_cast_disabled_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }

    if (showClearConfirm) {
        ClearCastConfirmDialog(
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                showClearConfirm = false
                TtsCastStore.clear(book.bookUrl)
                // clear 之后 get 返回全新配置（enabled=false），开关会跟着关掉，
                // 这是有意的：清空名册却还开着多角色，等于用四个兜底音色硬读
                expandedSpeaker = null
                revision++
            },
        )
    }
}

/**
 * 把分析结果翻译成一句人话。
 *
 * 四条分支的语气刻意不同：成功要说清「学到了多少」，全批失败要提示「可以再试」，
 * 没有可分析内容要说「跳过了」——因为分析器在「本章没有对话」时也会记进
 * `analyzedChapters`，不解释清楚用户会以为按钮失灵。
 */
private fun describeResult(result: TtsCastAnalyzer.Result?): String = when {
    result == null -> appCtx.getString(R.string.tts_cast_analyze_skipped)
    result.failedChunks > 0 && !result.hasProgress ->
        appCtx.getString(R.string.tts_cast_analyze_failed)
    result.hasProgress -> appCtx.getString(
        R.string.tts_cast_analyze_done,
        result.addedSpeakers,
        result.resolvedLines,
    )
    else -> appCtx.getString(R.string.tts_cast_analyze_nothing)
}

/**
 * 跑一次分析。
 *
 * 章节对象与段落都从数据库/排版层现取，而不是把 `contentList` 从朗读服务传进来：
 * 配置界面可能在朗读未启动时打开（用户在设置里预先配置），那时服务端还没有正文。
 * [TtsChapterUnits] 是朗读与预缓存共用的推导入口，用它拿到的段落与播放端同源。
 */
private suspend fun analyzeCurrentChapter(
    book: Book,
    chapterIndex: Int,
    ref: AiModelRef,
    force: Boolean,
): TtsCastAnalyzer.Result? = withContext(Dispatchers.IO) {
    val chapter: BookChapter = appDb.bookChapterDao.getChapter(book.bookUrl, chapterIndex)
        ?: return@withContext null
    // 排版要在传入的 scope 里跑；这里借用当前协程的上下文
    val unitsResult = TtsChapterUnits.of(book, chapter, CoroutineScope(coroutineContext))
    // 正文没下载完和排版失败对界面是同一个后果：这一章分析不了。
    // 不用 else 兜底，让编译器在 Result 新增变体时提醒这里也要处理。
    val units = when (unitsResult) {
        is TtsChapterUnits.Result.Ok -> unitsResult.units
        TtsChapterUnits.Result.ContentUnavailable -> return@withContext null
        TtsChapterUnits.Result.LayoutFailed -> return@withContext null
    }
    if (units.isEmpty()) return@withContext null
    TtsCastAnalyzer.analyzeChapter(
        bookUrl = book.bookUrl,
        paragraphs = units,
        chapterIndex = chapterIndex,
        chapterTitle = chapter.title,
        ref = ref,
        force = force,
    )
}

/** 分组标题。与 AI 设置页同一口径（小号、primary、左缩进 4dp）。 */
@Composable
private fun CastSectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp),
    )
}

@Composable
private fun CastCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(pageCardContainerColor()),
        content = content,
    )
}

/**
 * 一类兜底音色的输入行。
 *
 * 用行内输入框而不是「点开弹窗填」：四类音色通常是一起填的，
 * 每填一个都要开关一次弹窗，比直接原地编辑多四次交互。
 */
@Composable
private fun FallbackVoiceRow(
    label: String,
    hint: String,
    voiceId: String,
    onVoiceChange: (String) -> Unit,
    showDivider: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.width(72.dp),
            )
            VoiceField(
                value = voiceId,
                onValueChange = onVoiceChange,
                placeholder = hint,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = hint,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 72.dp, top = 2.dp),
        )
    }
    if (showDivider) CastRowDivider()
}

/**
 * 一个角色行。
 *
 * 折叠态只显示「名字 + 生效音色」，点击展开才露出音色输入、性别切换与删除：
 * 一本书的角色可能几十个，全展开会让这一页长到没法用，而多数角色
 * 用户只需要确认「它跟着哪条兜底音色」。
 */
@Composable
private fun SpeakerRow(
    speaker: TtsCastSpeaker,
    effectiveVoice: String,
    usingFallback: Boolean,
    expanded: Boolean,
    showDivider: Boolean,
    onToggleExpand: () -> Unit,
    onVoiceChange: (String) -> Unit,
    onKindChange: (TtsSpeakerKind) -> Unit,
    onRemove: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickableText(onToggleExpand)
                .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bottom_person),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = speaker.name,
                        fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(kindLabelRes(speaker.kind)),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (usingFallback) {
                        stringResource(R.string.tts_cast_voice_inherit, effectiveVoice.ifBlank {
                            appCtx.getString(R.string.tts_cast_voice_engine_default)
                        })
                    } else {
                        effectiveVoice
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (speaker.occurrenceCount > 0) {
                Text(
                    text = stringResource(R.string.tts_cast_occurrence, speaker.occurrenceCount),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.tts_cast_speaker_voice),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                VoiceField(
                    value = speaker.voiceId,
                    onValueChange = onVoiceChange,
                    placeholder = stringResource(R.string.tts_cast_speaker_voice_hint),
                )
                Text(
                    text = stringResource(R.string.tts_cast_speaker_kind),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KindChip(
                        text = stringResource(R.string.tts_cast_kind_male),
                        selected = speaker.kind == TtsSpeakerKind.MALE,
                        onClick = { onKindChange(TtsSpeakerKind.MALE) },
                    )
                    KindChip(
                        text = stringResource(R.string.tts_cast_kind_female),
                        selected = speaker.kind == TtsSpeakerKind.FEMALE,
                        onClick = { onKindChange(TtsSpeakerKind.FEMALE) },
                    )
                    KindChip(
                        text = stringResource(R.string.tts_cast_kind_unknown),
                        selected = speaker.kind == TtsSpeakerKind.UNKNOWN,
                        onClick = { onKindChange(TtsSpeakerKind.UNKNOWN) },
                    )
                }
                if (speaker.aliases.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.tts_cast_speaker_aliases,
                            speaker.aliases.joinToString("、"),
                        ),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clickableText(onRemove),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_outline_delete),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.tts_cast_speaker_remove),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
    if (showDivider) CastRowDivider()
}

/** 性别三选一的小胶囊。命中区 40dp：比视觉高度大一档，避免点不中。 */
@Composable
private fun KindChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f)
                }
            )
            .clickableText(onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

/**
 * 「识别本章角色」动作行。
 *
 * 两个入口：走 AI 识别（主操作）与强制重新识别（次级）。
 * 后者存在的理由：AI 会认错人，用户手动删掉错角色后，这一章已经被记进
 * `analyzedChapters`，不强制重来就再也学不到正确的名册了。
 */
@Composable
private fun AnalyzeRow(
    analyzing: Boolean,
    analyzedCount: Int,
    onAnalyze: (force: Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.tts_cast_analyze),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (analyzedCount > 0) {
                    stringResource(R.string.tts_cast_analyze_summary_count, analyzedCount)
                } else {
                    stringResource(R.string.tts_cast_analyze_summary)
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (analyzing) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(8.dp))
        } else {
            TextButton(onClick = { onAnalyze(false) }) {
                Text(
                    text = stringResource(R.string.tts_cast_analyze_action),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            TextButton(onClick = { onAnalyze(true) }) {
                Text(
                    text = stringResource(R.string.tts_cast_reanalyze_action),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    CastRowDivider()
}

@Composable
private fun ClearRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickableText(onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_outline_delete),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.tts_cast_clear),
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ClearCastConfirmDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
    io.legado.app.ui.widget.components.dialog.AppAdaptiveDialog(
        title = stringResource(R.string.tts_cast_clear_confirm_title),
        onDismiss = onDismiss,
        description = stringResource(R.string.tts_cast_clear_confirm_message),
        buttons = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.tts_cast_clear),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
    ) {}
}

/**
 * 「立即应用」行。
 *
 * 配置改动默认在下一章生效（换章时重新规划播放单元）。这一行是给
 * 「现在就想听出区别」的用户的一次性开关：点了才会打断当前队列重建。
 * 之所以要用户显式点，是因为音色输入框逐字符写库，自动重建会把播放打散。
 */
@Composable
private fun ApplyNowRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickableText(onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh_black_24dp),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.tts_cast_apply_now),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.tts_cast_apply_now_summary),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 音色输入框。
 *
 * 没有复用 `AiTextField`：那个封装强制 `label` 必填并渲染成 `Text(label)`，
 * 而这里的标签已经由行首的固定宽度文字承担，再带一个 label 会多出一行空白占位。
 */
@Composable
private fun VoiceField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        placeholder = {
            Text(text = placeholder, fontSize = 12.sp, maxLines = 1)
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
    )
}

@Composable
private fun CastRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 60.dp, end = 14.dp),
        thickness = 0.6.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

private fun kindLabelRes(kind: TtsSpeakerKind): Int = when (kind) {
    TtsSpeakerKind.NARRATOR -> R.string.tts_cast_kind_narrator
    TtsSpeakerKind.MALE -> R.string.tts_cast_kind_male
    TtsSpeakerKind.FEMALE -> R.string.tts_cast_kind_female
    TtsSpeakerKind.UNKNOWN -> R.string.tts_cast_kind_unknown
}
