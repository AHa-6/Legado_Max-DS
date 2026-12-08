package io.legado.app.ui.book.readRecord.legacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.legado.app.ui.book.readRecord.readRecordSecondaryTextColor
import io.legado.app.ui.theme.AppDimens

@Composable
internal fun LegacySectionCard(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(AppDimens.panelRowIconBoxCornerRadius),
        color = legacyContainerColor(),
        border = legacyCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(AppDimens.manageCardPadding),
            verticalArrangement = Arrangement.spacedBy(AppDimens.cardSpacing)
        ) {
            LegacySectionHeader(title = title, subtitle = subtitle)
            content()
        }
    }
}

@Composable
internal fun LegacySectionHeader(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = readRecordSecondaryTextColor()
            )
        }
    }
}

@Composable
internal fun LegacyStat(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    valueStyle: TextStyle = MaterialTheme.typography.titleMedium
) {
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(AppDimens.shelfProgressThickness)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = readRecordSecondaryTextColor()
        )
        Text(
            text = value,
            style = valueStyle,
            color = legacyAccentColor(),
            fontWeight = FontWeight.Bold
        )
    }
}
