package io.legado.app.ui.book.readRecord.achievement

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.legado.app.R
import io.legado.app.ui.book.readRecord.readRecordTopBarColors
import io.legado.app.ui.theme.pageTopBarBackground

/** Reference toolbar content with natural height: large type must never clip the heading. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CichenAchievementTopBar(
    modifier: Modifier = Modifier,
    enabled: Boolean,
    onBackClick: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
) {
    val colors = readRecordTopBarColors()
    CompositionLocalProvider(LocalContentColor provides colors.contentColor) {
        Row(
            modifier = modifier.fillMaxWidth()
                .pageTopBarBackground(colors)
                .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                .heightIn(min = CichenAchievementDimens.toolbarMinHeight)
                .padding(vertical = CichenAchievementDimens.summaryDurationGap),
            horizontalArrangement = Arrangement.spacedBy(CichenAchievementDimens.summaryDurationGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBackClick) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            CichenAchievementTitle(modifier = Modifier.weight(1f))
            CichenReadRecordAction(enabled = enabled, onEnabledChange = onEnabledChange)
        }
    }
}
