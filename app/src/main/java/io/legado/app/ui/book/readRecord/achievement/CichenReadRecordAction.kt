package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HistoryToggleOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import io.legado.app.R

/** Same toolbar action as the pinned reference; the existing tracking owner settles sessions. */
@Composable
internal fun CichenReadRecordAction(
    modifier: Modifier = Modifier,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    val status = stringResource(if (enabled) R.string.rr_cichen_record_on else R.string.rr_cichen_record_off)
    IconButton(
        onClick = { onEnabledChange(!enabled) },
        modifier = modifier
            .sizeIn(
                minWidth = CichenAchievementDimens.minimumTouchTarget,
                minHeight = CichenAchievementDimens.minimumTouchTarget,
            )
            .semantics {
                role = Role.Switch
                stateDescription = status
            },
    ) {
        Icon(
            imageVector = if (enabled) Icons.Default.History else Icons.Default.HistoryToggleOff,
            contentDescription = stringResource(if (enabled) R.string.rr_close_record else R.string.rr_open_record),
        )
    }
}

/** A natural-height title keeps the two reference lines readable at larger system font scales. */
@Composable
internal fun CichenAchievementTitle(modifier: Modifier = Modifier) {
    Column(modifier = modifier.heightIn(min = CichenAchievementDimens.minimumTouchTarget)) {
        Text(
            text = stringResource(R.string.rr_total_read_achievement),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = stringResource(R.string.rr_ach_subtitle),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
