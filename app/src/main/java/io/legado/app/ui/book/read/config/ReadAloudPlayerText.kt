package io.legado.app.ui.book.read.config

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.help.ai.TtsCastManualKind
import io.legado.app.help.ai.TtsCastSegmentKey
import io.legado.app.help.ai.TtsCastManualOverride
import io.legado.app.ui.book.read.config.ReadAloudPlayerAction.Command
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.composePanelShape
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
    val currentIndex = readAloudPlayerParagraphListIndex(playerState.paragraphs, playerState.currentParagraph)
    LaunchedEffect(
        playerState.bookUrl,
        playerState.textView.chapterIndex,
        playerState.textView.followsPlayback,
        currentIndex,
    ) {
        if (playerState.textView.followsPlayback && currentIndex >= 0) {
            listState.scrollToItem(currentIndex)
        }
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
        modifier = modifier
            .fillMaxSize()
            .clip(composePanelShape())
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentPadding = PaddingValues(
            horizontal = AppDimens.playerParagraphPaddingHorizontal,
            vertical = AppDimens.playerParagraphPaddingVertical,
        ),
        verticalArrangement = Arrangement.spacedBy(AppDimens.playerParagraphSpacing),
    ) {
        itemsIndexed(
            items = playerState.paragraphs,
            key = { index, item -> "${playerState.textView.chapterIndex}:${item.id}:$index" },
        ) { _, paragraph ->
            ReadAloudPlayerTextParagraph(paragraph, playerState, onAction)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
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

    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = AppDimens.bookInfoTouchTarget)
                .combinedClickable(
                    role = Role.Button,
                    onClick = {},
                    onLongClick = {
                        onAction(ReadAloudPlayerAction.StopFollowingText)
                        showStartMenu = true
                    },
                )
                .padding(vertical = AppDimens.playerParagraphSpacing),
        ) {
            if (!playerState.multiVoice) {
                TranscriptText(paragraph.text, activeParagraph, dialogue = false, highlight = false)
            } else {
                readAloudPlayerTextParts(paragraph).forEach { part ->
                    val segment = part.segment
                    val canCorrect = segment != null && segment.key.dialogueIndex >= 0
                    if (canCorrect) {
                        val dialogue = requireNotNull(segment)
                        TextButton(
                            onClick = { speakerMenuKey = dialogue.key },
                            modifier = Modifier.heightIn(min = AppDimens.bookInfoTouchTarget),
                        ) {
                            Text(
                                text = speakerTag(dialogue),
                                color = if (dialogue.key == playerState.currentSegmentKey) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else ReadAloudPlayerColors.onSurface,
                            )
                        }
                        TranscriptText(part.text, activeParagraph,
                            dialogue = dialogue.isDialogue,
                            highlight = dialogue.key == playerState.currentSegmentKey)
                    } else {
                        TranscriptText(part.text, activeParagraph, dialogue = false, highlight = false)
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
private fun TranscriptText(text: String, activeParagraph: Boolean, dialogue: Boolean, highlight: Boolean) {
    val shape = RoundedCornerShape(6.dp)
    val dialogueDecoration = when {
        highlight -> Modifier.clip(shape)
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .border(1.dp, MaterialTheme.colorScheme.secondary, shape)
            .padding(horizontal = 8.dp, vertical = AppDimens.playerParagraphSpacing)
        dialogue -> Modifier.clip(shape)
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.16f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 8.dp, vertical = AppDimens.playerParagraphSpacing)
        else -> Modifier.padding(vertical = AppDimens.playerParagraphSpacing)
    }
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth().then(dialogueDecoration),
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = if (activeParagraph || highlight) FontWeight.SemiBold else FontWeight.Normal,
        color = if (highlight) MaterialTheme.colorScheme.onSecondaryContainer
            else if (activeParagraph) ReadAloudPlayerColors.onSurface
            else ReadAloudPlayerColors.onSurfaceSubtle,
    )
}

private data class ReadAloudPlayerTextPart(val text: String, val segment: ReadAloudPlayerTextSegment?)

private fun readAloudPlayerTextParts(paragraph: ReadAloudPlayerParagraph): List<ReadAloudPlayerTextPart> {
    val parts = mutableListOf<ReadAloudPlayerTextPart>()
    var cursor = 0
    paragraph.segments.sortedBy { it.key.charStart }.forEach { segment ->
        val start = segment.key.charStart
        val end = start + segment.text.length
        if (start < cursor || start < 0 || end > paragraph.text.length ||
            !paragraph.text.startsWith(segment.text, start)
        ) return@forEach
        if (start > cursor) parts += ReadAloudPlayerTextPart(paragraph.text.substring(cursor, start), null)
        parts += ReadAloudPlayerTextPart(segment.text, segment)
        cursor = end
    }
    if (cursor < paragraph.text.length) parts += ReadAloudPlayerTextPart(paragraph.text.substring(cursor), null)
    return parts.ifEmpty { listOf(ReadAloudPlayerTextPart(paragraph.text, null)) }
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
