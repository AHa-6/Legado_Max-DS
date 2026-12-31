package io.legado.app.ui.book.read.config

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import io.legado.app.R
import io.legado.app.help.ai.TtsCastManualKind
import io.legado.app.help.ai.TtsCastSegmentKey
import io.legado.app.help.ai.TtsCastManualOverride
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import kotlinx.coroutines.flow.collect

/** The transcript follows playback until a user browses; paragraph actions are explicit playback commands. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReadAloudPlayerText(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val listState = rememberLazyListState()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val currentIndex = readAloudPlayerParagraphListIndex(playerState.paragraphs, playerState.currentParagraph)
    LaunchedEffect(
        playerState.bookUrl,
        playerState.textView.chapterIndex,
        playerState.textView.followsPlayback,
        currentIndex, viewport, playerState.textLoading, playerState.multiVoice,
    ) {
        if (playerState.textLoading || !playerState.textView.followsPlayback || currentIndex < 0 || viewport.height == 0) {
            return@LaunchedEffect
        }
        // 隔章跳转时先让目标进入可测范围；按实际段高（含角色入口）保留上下文。
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == currentIndex }) {
            listState.scrollToItem(currentIndex)
        }
        val layout = listState.layoutInfo
        val active = layout.visibleItemsInfo.firstOrNull { it.index == currentIndex } ?: return@LaunchedEffect
        val space = layout.viewportSize.height - layout.beforeContentPadding - layout.afterContentPadding
        val offset = (space - active.size).coerceAtLeast(0) / 2
        listState.scrollToItem(currentIndex, -offset)
    }
    LaunchedEffect(listState, playerState.textView.followsPlayback) {
        if (!playerState.textView.followsPlayback) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) onAction(ReadAloudPlayerAction.StopFollowingText)
        }
    }
    if (playerState.textLoading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            PlayerLoadingBars()
        }
        return
    }
    if (playerState.paragraphs.isEmpty()) {
        PlayerTextPlaceholder(modifier = modifier, playerState = playerState, onAction = onAction)
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().onSizeChanged { viewport = it },
        contentPadding = PaddingValues(vertical = AppDimens.bookInfoSectionSpacing),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSectionSpacing),
    ) {
        itemsIndexed(
            items = playerState.paragraphs,
            key = { index, item -> "${playerState.textView.chapterIndex}:${item.id}:$index" },
        ) { _, paragraph ->
            ReadAloudPlayerTextParagraph(paragraph, playerState, onAction)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun ReadAloudPlayerTextParagraph(
    paragraph: ReadAloudPlayerParagraph,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val activeParagraph = paragraph.id == playerState.currentParagraph
    var showStartMenu by remember(playerState.textView.chapterIndex, paragraph.id) { mutableStateOf(false) }
    var speakerMenuKey by remember(playerState.textView.chapterIndex, paragraph.id) {
        mutableStateOf<TtsCastSegmentKey?>(null)
    }
    var createSpeakerKey by remember(playerState.textView.chapterIndex, paragraph.id) {
        mutableStateOf<TtsCastSegmentKey?>(null)
    }
    var showCreateSpeaker by remember(playerState.textView.chapterIndex, paragraph.id) { mutableStateOf(false) }
    var newSpeakerName by remember(playerState.textView.chapterIndex, paragraph.id) { mutableStateOf("") }
    val selectedSegment = paragraph.segments.singleOrNull { it.key == speakerMenuKey }
    val createSpeakerSegment = paragraph.segments.singleOrNull { it.key == createSpeakerKey }

    val dialogues = remember(paragraph, playerState.multiVoice) {
        if (playerState.multiVoice) validDialogueRanges(paragraph) else emptyList()
    }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val currentKey = playerState.currentSegmentKey?.takeIf { activeParagraph }
    // 只标注原文区间，不拼接片段或插入标签，避免标点脱行及纠正坐标偏移。
    val transcript = remember(paragraph.text, dialogues, currentKey, colors) {
        buildAnnotatedString {
            append(paragraph.text)
            dialogues.forEach { segment ->
                val start = segment.key.charStart
                val style = when {
                    segment.key == currentKey -> SpanStyle(
                        color = colors.onSecondaryContainer, background = colors.secondaryContainer,
                    )
                    segment.isDialogue -> SpanStyle(color = colors.primary)
                    else -> return@forEach
                }
                addStyle(style, start, start + segment.text.length)
            }
        }
    }
    Box {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.bookInfoTouchTarget)
                .combinedClickable(
                    role = Role.Button,
                    onClick = {},
                    onLongClick = {
                        onAction(ReadAloudPlayerAction.StopFollowingText)
                        showStartMenu = true
                    },
                ),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = transcript,
                modifier = Modifier.fillMaxWidth(),
                style = if (activeParagraph) typography.bodyLarge.copy(
                    fontSize = typography.titleLarge.fontSize,
                    lineHeight = typography.headlineSmall.lineHeight,
                    fontWeight = FontWeight.SemiBold,
                ) else typography.bodyLarge,
                color = if (activeParagraph) colors.onSurface else colors.onSurfaceVariant,
            )
            if (dialogues.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSmallSpacing)) {
                    dialogues.forEach { dialogue ->
                        TextButton(
                            onClick = { speakerMenuKey = dialogue.key },
                            modifier = Modifier.sizeIn(
                                minWidth = AppDimens.bookInfoTouchTarget, minHeight = AppDimens.bookInfoTouchTarget,
                            ),
                            contentPadding = PaddingValues(horizontal = AppDimens.bookInfoSmallSpacing),
                        ) {
                            Text(
                                text = speakerTag(dialogue),
                                style = typography.labelMedium,
                                color = if (dialogue.key == currentKey) colors.primary else colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        DropdownMenu(
            expanded = showStartMenu || selectedSegment != null,
            onDismissRequest = {
                showStartMenu = false
                speakerMenuKey = null
            },
        ) {
            if (selectedSegment == null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.read_aloud_player_start_here)) },
                    onClick = {
                        showStartMenu = false
                        readAloudPlayerStartAction(
                            playerState.textView,
                            playerState.paragraphs,
                            paragraph.id,
                        )?.let(onAction)
                    },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                )
            } else {
                DropdownMenuItem(
                    text = { Text(selectedSegment.text) },
                    enabled = false,
                    onClick = {},
                )
                DropdownMenuItem(
                    text = { Text("${stringResource(R.string.read_aloud_player_speaker_source)}：${speakerSource(selectedSegment)}") },
                    enabled = false,
                    onClick = {},
                )
                DropdownMenuItem(
                    text = {
                        Text("${stringResource(R.string.read_aloud_player_speaker_voice)}：" +
                            selectedSegment.voiceId.takeIf { it.isNotBlank() }
                                .orEmpty().ifBlank { stringResource(R.string.read_aloud_player_speaker_default_voice) })
                    },
                    enabled = false,
                    onClick = {},
                )
                playerState.castSpeakers.forEach { speaker ->
                    DropdownMenuItem(
                        text = { Text(speaker.name) },
                        onClick = {
                            onCorrection(selectedSegment.key,
                                TtsCastManualOverride(TtsCastManualKind.SPEAKER, speaker.name), false,
                                playerState, onAction)
                            speakerMenuKey = null
                        },
                        modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.read_aloud_player_speaker_narrator)) },
                    onClick = {
                        onCorrection(selectedSegment.key,
                            TtsCastManualOverride(TtsCastManualKind.NARRATOR), false,
                            playerState, onAction)
                        speakerMenuKey = null
                    },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.read_aloud_player_speaker_unknown)) },
                    onClick = {
                        onCorrection(selectedSegment.key,
                            TtsCastManualOverride(TtsCastManualKind.UNKNOWN), false,
                            playerState, onAction)
                        speakerMenuKey = null
                    },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.read_aloud_player_speaker_restore_auto)) },
                    onClick = {
                        onCorrection(selectedSegment.key, null, false, playerState, onAction)
                        speakerMenuKey = null
                    },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.read_aloud_player_speaker_create)) },
                    onClick = {
                        createSpeakerKey = selectedSegment.key
                        speakerMenuKey = null
                        newSpeakerName = ""
                        showCreateSpeaker = true
                    },
                    modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                )
            }
        }
    }

    if (showCreateSpeaker && createSpeakerSegment != null) {
        AlertDialog(
            onDismissRequest = {
                showCreateSpeaker = false
                createSpeakerKey = null
            },
            title = { Text(stringResource(R.string.read_aloud_player_speaker_create)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing)) {
                    Text(stringResource(R.string.read_aloud_player_speaker_create_hint))
                    OutlinedTextField(
                        value = newSpeakerName,
                        onValueChange = { newSpeakerName = it },
                        label = { Text(stringResource(R.string.read_aloud_player_speaker_name)) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newSpeakerName.trim().isNotEmpty(),
                    onClick = {
                        onCorrection(createSpeakerSegment.key,
                            TtsCastManualOverride(TtsCastManualKind.SPEAKER, newSpeakerName.trim()), true,
                            playerState, onAction)
                        showCreateSpeaker = false
                        createSpeakerKey = null
                    },
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showCreateSpeaker = false
                    createSpeakerKey = null
                }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun speakerTag(segment: ReadAloudPlayerTextSegment): String {
    val name = when (segment.manualKind) {
        TtsCastManualKind.NARRATOR -> stringResource(R.string.read_aloud_player_speaker_narrator)
        TtsCastManualKind.UNKNOWN -> stringResource(R.string.read_aloud_player_speaker_unknown)
        else -> segment.speakerName ?: stringResource(R.string.read_aloud_player_speaker_unknown)
    }
    return when (segment.source) {
        ReadAloudPlayerAttributionSource.MANUAL -> stringResource(R.string.read_aloud_player_speaker_manual, name)
        ReadAloudPlayerAttributionSource.AUTOMATIC -> stringResource(R.string.read_aloud_player_speaker_auto, name)
        ReadAloudPlayerAttributionSource.LOCAL -> stringResource(R.string.read_aloud_player_speaker_local, name)
        ReadAloudPlayerAttributionSource.UNKNOWN -> name
    }
}

@Composable
private fun speakerSource(segment: ReadAloudPlayerTextSegment): String = when (segment.source) {
    ReadAloudPlayerAttributionSource.MANUAL -> stringResource(R.string.read_aloud_player_speaker_source_manual)
    ReadAloudPlayerAttributionSource.AUTOMATIC -> stringResource(R.string.read_aloud_player_speaker_source_auto)
    ReadAloudPlayerAttributionSource.LOCAL -> stringResource(R.string.read_aloud_player_speaker_source_local)
    ReadAloudPlayerAttributionSource.UNKNOWN -> stringResource(R.string.read_aloud_player_speaker_source_unknown)
}

private fun onCorrection(
    key: TtsCastSegmentKey,
    override: TtsCastManualOverride?,
    createSpeaker: Boolean,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    val identity = playerState.manualAttributionIdentity ?: return
    onAction(ReadAloudPlayerAction.CorrectDialogueAttribution(identity, key, override, createSpeaker))
}

/** If text cannot be shown, retain the service preview and an explicit retry. */
@Composable
private fun PlayerTextPlaceholder(
    modifier: Modifier = Modifier,
    playerState: ReadAloudPlayerState,
    onAction: (ReadAloudPlayerAction) -> Unit,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(AppDimens.playerParagraphPaddingHorizontal),
        verticalArrangement = Arrangement.spacedBy(AppDimens.bookInfoSpacing),
    ) {
        if (playerState.previewText.isNotBlank()) {
            Text(
                text = stringResource(R.string.read_aloud_player_current_text),
                style = MaterialTheme.typography.labelMedium,
                color = ReadAloudPlayerColors.onSurfaceMuted,
            )
            Text(
                text = playerState.previewText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ReadAloudPlayerColors.onSurface,
            )
        }
        Text(
            text = stringResource(
                if (playerState.textFailed) R.string.read_aloud_player_text_failed
                else R.string.read_aloud_player_text_pending,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = ReadAloudPlayerColors.onSurfaceMuted,
        )
        TextButton(
            onClick = { onAction(Command.RETRY_TEXT) },
            enabled = playerState.hasBook,
            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
        ) {
            Text(
                text = stringResource(R.string.read_aloud_player_reload_text),
                color = ReadAloudPlayerColors.onSurface,
            )
        }
    }
}

private fun validDialogueRanges(paragraph: ReadAloudPlayerParagraph): List<ReadAloudPlayerTextSegment> {
    var cursor = 0
    return paragraph.segments.sortedBy { it.key.charStart }.filter { segment ->
        val start = segment.key.charStart
        if (start < cursor || !paragraph.text.startsWith(segment.text, start)) return@filter false
        cursor = start + segment.text.length
        segment.key.dialogueIndex >= 0
    }
}
