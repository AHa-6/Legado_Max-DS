package io.legado.app.ui.book.readRecord

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.R
import io.legado.app.ui.book.readRecord.achievement.CichenAchievementHero
import io.legado.app.ui.book.readRecord.legacy.legacyAchievementItems
import io.legado.app.ui.theme.pageTopBarBackground

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadAchievementScreen(
    viewModel: ReadRecordViewModel = viewModel(),
    onBackClick: () -> Unit,
) {
    val state by viewModel.achievementState.collectAsStateWithLifecycle()
    val enableReadRecord by viewModel.enableReadRecord.collectAsStateWithLifecycle()
    val topBarColors = readRecordTopBarColors()
    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            TopAppBar(
                modifier = Modifier.pageTopBarBackground(topBarColors),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                    navigationIconContentColor = topBarColors.contentColor,
                    titleContentColor = topBarColors.contentColor,
                    actionIconContentColor = topBarColors.contentColor,
                ),
                title = {
                    Column {
                        Text(
                            stringResource(R.string.rr_total_read_achievement),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            stringResource(R.string.rr_ach_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = topBarColors.contentColor.copy(alpha = 0.72f),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
            )
        },
    ) { paddingValues ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(paddingValues), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            AchievementContent(
                state = state,
                enableReadRecord = enableReadRecord,
                onEnableReadRecord = viewModel::setEnableReadRecord,
                onDateSelected = viewModel::setAchievementDate,
                modifier = Modifier.padding(paddingValues),
            )
        }
    }
}

@Composable
private fun AchievementContent(
    modifier: Modifier,
    state: ReadRecordUiState,
    enableReadRecord: Boolean,
    onEnableReadRecord: (Boolean) -> Unit,
    onDateSelected: (java.time.LocalDate?) -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "cichen:hero") {
            CichenAchievementHero(
                totalReadTime = state.totalReadTime,
                bookCount = state.latestRecords.size,
                currentStreak = state.currentStreak,
            )
        }
        item(key = "cichen:record-switch") {
            ReadRecordSwitch(
                enabled = enableReadRecord,
                onEnabledChange = onEnableReadRecord,
            )
        }
        legacyAchievementItems(state, onDateSelected)
    }
}

@Composable
private fun ReadRecordSwitch(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .semantics { role = Role.Switch },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.History,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.rr_cichen_record_switch), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(if (enabled) R.string.rr_cichen_record_on else R.string.rr_cichen_record_off),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onEnabledChange,
            modifier = Modifier.semantics { role = Role.Switch },
        )
    }
}

@Composable
fun ReadAchievementContent(onBackClick: () -> Unit) {
    ReadAchievementScreen(onBackClick = onBackClick)
}
