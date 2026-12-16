package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight

@Composable
internal fun CichenSectionCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = cichenAchievementPanelShape(),
        color = cichenAchievementCardColor(),
        border = cichenAchievementCardBorder(),
    ) {
        Column(
            modifier = Modifier.padding(CichenAchievementDimens.sectionPadding),
            verticalArrangement = Arrangement.spacedBy(CichenAchievementDimens.metricGap),
        ) {
            CichenSectionHeader(title = title, subtitle = subtitle)
            content()
        }
    }
}

@Composable
internal fun CichenSectionHeader(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String,
) {
    Column(modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cichenAchievementSecondaryTextColor())
    }
}
