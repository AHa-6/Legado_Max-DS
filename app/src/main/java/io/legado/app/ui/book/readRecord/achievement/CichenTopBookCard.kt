package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.utils.formatReadDuration

@Composable
internal fun CichenTopBookCard(
    modifier: Modifier = Modifier,
    record: ReadRecord,
) {
    val context = LocalContext.current
    val unknownAuthor = stringResource(R.string.rr_unknown_author)
    Surface(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = cichenAchievementActionShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = CichenAchievementDimens.sectionPadding,
                vertical = CichenAchievementDimens.metricGap,
            ),
            horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(shape = CircleShape, color = cichenAchievementBadgeColor()) {
                Image(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.padding(CichenAchievementDimens.summaryTitleGap)
                        .size(CichenAchievementDimens.metricIconSize),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(record.bookName, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(record.bookAuthor.ifBlank { unknownAuthor }, style = MaterialTheme.typography.bodySmall, color = cichenAchievementSecondaryTextColor())
            }
            Text(
                text = formatReadDuration(context, record.readTime),
                style = MaterialTheme.typography.labelLarge,
                color = cichenAchievementAccentColor(),
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
