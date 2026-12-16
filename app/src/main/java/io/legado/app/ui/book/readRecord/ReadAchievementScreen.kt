package io.legado.app.ui.book.readRecord

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.ui.book.readRecord.achievement.CichenAchievementContent
import io.legado.app.ui.book.readRecord.achievement.CichenAchievementTopBar
import io.legado.app.ui.widget.components.AppScaffold

@Composable
fun ReadAchievementScreen(
    viewModel: ReadRecordViewModel = viewModel(),
    onBackClick: () -> Unit,
) {
    val state by viewModel.achievementState.collectAsStateWithLifecycle()
    val enableReadRecord by viewModel.enableReadRecord.collectAsStateWithLifecycle()
    AppScaffold(
        topBar = {
            CichenAchievementTopBar(
                enabled = enableReadRecord,
                onBackClick = onBackClick,
                onEnabledChange = viewModel::setEnableReadRecord,
            )
        },
    ) { paddingValues ->
        // The toolbar owns the top inset. Offset the viewport once; the list owns bottom padding.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            if (state.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                CichenAchievementContent(
                    state = state,
                    onDateSelected = viewModel::setAchievementDate,
                )
            }
        }
    }
}
