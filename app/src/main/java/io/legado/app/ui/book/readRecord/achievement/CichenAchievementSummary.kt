package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.help.config.AppConfig

/** SummaryCard from GEd520/legados@83b05e2: text and the cover stack share one row. */
@Composable
internal fun CichenAchievementSummary(
    modifier: Modifier = Modifier,
    totalReadTime: Long,
    records: List<ReadRecord>,
    coverProvider: suspend (ReadRecord) -> String?,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val recentRecords = remember(records) { records.sortedByDescending { it.lastRead }.take(3) }
    val duration = formatCichenSummaryDuration(context, totalReadTime)
    val prefix = stringResource(R.string.rr_cichen_read_prefix)
    val suffix = stringResource(R.string.rr_cichen_read_suffix)
    val countStyle = MaterialTheme.typography.headlineMedium.toSpanStyle().copy(
        color = cichenAchievementAccentColor(), fontWeight = FontWeight.Bold,
    )
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = CichenAchievementDimens.summaryContentPadding,
                vertical = CichenAchievementDimens.summaryVerticalPadding,
            )
            .heightIn(min = CichenAchievementDimens.minimumTouchTarget)
            .shadow(
                if (AppConfig.isEInkMode || MaterialTheme.colorScheme.background.luminance() < 0.18f) 0.dp else 8.dp,
                RoundedCornerShape(16.dp),
                clip = false,
            )
            .semantics(mergeDescendants = true) {}
            .then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)),
        shape = cichenAchievementSummaryShape(),
        color = cichenAchievementSummaryColor(),
        border = cichenAchievementSummaryBorder(),
    ) {
        // Keep the reference row even on a phone: only the text wraps when fonts grow.
        Row(
            modifier = Modifier.fillMaxWidth().padding(CichenAchievementDimens.summaryContentPadding),
            horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.summaryCoverOffset),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.rr_total_read_achievement),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = cichenAchievementSecondaryTextColor(),
                )
                Spacer(Modifier.height(CichenAchievementDimens.summaryTitleGap))
                Text(
                    text = buildAnnotatedString {
                        append(prefix)
                        withStyle(countStyle) { append(records.size.toString()) }
                        append(suffix)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(CichenAchievementDimens.summaryDurationGap))
                Text(
                    text = stringResource(R.string.rr_feedback_summary_duration, duration),
                    style = MaterialTheme.typography.bodySmall,
                    color = cichenAchievementSecondaryTextColor(),
                )
            }
            if (recentRecords.isNotEmpty()) {
                CichenBookStack(records = recentRecords, coverProvider = coverProvider)
            }
        }
    }
}
