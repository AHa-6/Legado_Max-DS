package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.ui.book.readRecord.readRecordSecondaryTextColor
import io.legado.app.ui.theme.AppDimens
import io.legado.app.utils.formatReadDuration

@Composable
fun LegacyAchievementTopBook(
    modifier: Modifier = Modifier,
    record: ReadRecord
) {
    val context = LocalContext.current
    val unknownAuthor = stringResource(R.string.rr_unknown_author)
    Surface(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(AppDimens.manageCardPadding),
        color = legacyContainerColor(),
        border = legacyCardBorder()
    ) {
        Row(
            modifier = Modifier.padding(AppDimens.manageCardPadding),
            horizontalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = CircleShape, color = legacyTrackColor()) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = legacyAccentColor(),
                    modifier = Modifier.padding(AppDimens.bookInfoSectionSpacing)
                        .size(AppDimens.panelRowIconSize)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.bookName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = record.bookAuthor.ifBlank { unknownAuthor },
                    style = MaterialTheme.typography.bodySmall,
                    color = readRecordSecondaryTextColor()
                )
                Text(
                    text = formatReadDuration(context, record.readTime),
                    style = MaterialTheme.typography.labelLarge,
                    color = legacyAccentColor(),
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}