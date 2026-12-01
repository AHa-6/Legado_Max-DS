package io.legado.app.ui.book.readRecord

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Context
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.legado.app.R
import io.legado.app.ui.theme.pageTopBarBackground
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.ui.book.readRecord.components.HeatmapCalendarSection
import io.legado.app.ui.book.readRecord.components.HeatmapMode
import io.legado.app.utils.formatReadDuration
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadAchievementScreen(
    viewModel: ReadRecordViewModel = viewModel(),
    onBackClick: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    val topBarColors = readRecordTopBarColors()

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            TopAppBar(
                modifier = Modifier.pageTopBarBackground(topBarColors),
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent,
                    navigationIconContentColor = topBarColors.contentColor,
                    titleContentColor = topBarColors.contentColor,
                    actionIconContentColor = topBarColors.contentColor
                ),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.rr_total_read_achievement),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = stringResource(R.string.rr_ach_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = topBarColors.contentColor.copy(alpha = 0.72f)
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        } else {
            AchievementContent(
                state = state,
                onDateSelected = viewModel::setSelectedDate,
                modifier = Modifier.padding(paddingValues)
            )
        }
    }
}

@Composable
private fun AchievementContent(
    modifier: Modifier = Modifier,
    state: ReadRecordUiState,
    onDateSelected: (LocalDate?) -> Unit
) {
    val context = LocalContext.current
    val activeDates = remember(state.dailyReadTimes, state.dailyReadCounts) {
        (state.dailyReadTimes.keys + state.dailyReadCounts.keys).filter { date ->
            (state.dailyReadTimes[date] ?: 0L) > 0L || (state.dailyReadCounts[date] ?: 0) > 0
        }.toSet()
    }
    val longestStreak = remember(activeDates) { calculateLongestStreak(activeDates) }
    val currentStreak = remember(activeDates) { calculateCurrentStreak(activeDates) }
    val bestReadDay = remember(state.dailyReadTimes) {
        state.dailyReadTimes.maxByOrNull { it.value }
    }
    val level = remember(state.totalReadTime, context) {
        calculateAchievementLevel(context, state.totalReadTime)
    }
    val milestones = remember(state, longestStreak, context) {
        buildMilestones(context, state, longestStreak)
    }
    val highlights = remember(state, bestReadDay, longestStreak, context) {
        buildHighlights(context, state, bestReadDay, longestStreak)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            AchievementHeroCard(
                level = level,
                totalReadTime = state.totalReadTime,
                bookCount = state.latestRecords.size,
                currentStreak = currentStreak
            )
        }

        item {
            MetricGrid(
                metrics = listOf(
                    AchievementMetric(
                        stringResource(R.string.rr_ach_metric_total_time),
                        formatHeroDuration(context, state.totalReadTime),
                        Icons.Default.Schedule
                    ),
                    AchievementMetric(
                        stringResource(R.string.rr_ach_metric_books),
                        stringResource(R.string.rr_ach_books_value, state.latestRecords.size),
                        Icons.Default.MenuBook
                    ),
                    AchievementMetric(
                        stringResource(R.string.rr_ach_metric_active_days),
                        stringResource(R.string.rr_ach_days_value, activeDates.size),
                        Icons.Default.CalendarMonth
                    ),
                    AchievementMetric(
                        stringResource(R.string.rr_ach_metric_longest_streak),
                        stringResource(R.string.rr_ach_days_value, longestStreak),
                        Icons.Default.LocalFireDepartment
                    )
                )
            )
        }

        item {
            SectionCard(
                title = stringResource(R.string.rr_ach_heatmap_title),
                subtitle = stringResource(R.string.rr_ach_heatmap_subtitle)
            ) {
                HeatmapCalendarSection(
                    dailyReadCounts = state.dailyReadCounts,
                    dailyReadTimes = state.dailyReadTimes,
                    currentMode = HeatmapMode.TIME,
                    selectedDate = state.selectedDate,
                    onDateSelected = onDateSelected
                )
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.rr_ach_milestones_title),
                subtitle = stringResource(R.string.rr_ach_milestones_subtitle)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    milestones.forEach { milestone ->
                        MilestoneRow(milestone = milestone)
                    }
                }
            }
        }

        item {
            SectionCard(
                title = stringResource(R.string.rr_ach_highlights_title),
                subtitle = stringResource(R.string.rr_ach_highlights_subtitle)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    highlights.forEach { highlight ->
                        HighlightRow(highlight = highlight)
                    }
                }
            }
        }

        if (state.readTimeRecords.isNotEmpty()) {
            item {
                SectionHeader(
                    title = stringResource(R.string.rr_ach_top_books_title),
                    subtitle = stringResource(R.string.rr_ach_top_books_subtitle)
                )
            }
            items(state.readTimeRecords.take(5), key = { "${it.deviceId}|${it.bookName}|${it.bookAuthor}" }) { record ->
                TopBookRow(record = record)
            }
        }
    }
}

@Composable
private fun AchievementHeroCard(
    level: AchievementLevel,
    totalReadTime: Long,
    bookCount: Int,
    currentStreak: Int
) {
    val context = LocalContext.current
    val shape = RoundedCornerShape(20.dp)
    val progress = level.progressToNext

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = readRecordCardContainerColor(),
        border = readRecordCardBorder()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.rr_ach_level_label),
                        style = MaterialTheme.typography.labelSmall,
                        color = readRecordSecondaryTextColor(),
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = level.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = level.caption,
                        style = MaterialTheme.typography.bodyMedium,
                        color = readRecordSecondaryTextColor()
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = adaptiveIconContainerColor(MaterialTheme.colorScheme.primary),
                    border = BorderStroke(
                        width = 1.dp,
                        color = adaptiveIconContainerBorderColor(MaterialTheme.colorScheme.primary)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .padding(12.dp)
                            .size(46.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.EmojiEvents,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = stringResource(R.string.rr_ach_level_value, level.level),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(7.dp)),
                    color = achievementAccentColor(),
                    trackColor = achievementTrackColor()
                )
                Text(
                    text = level.nextHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = readRecordSecondaryTextColor()
                )
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = achievementInsetColor()
            ) {
                Row(
                    modifier = Modifier.padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    QuietHeroStat(
                        label = stringResource(R.string.rr_ach_stat_total_time),
                        value = formatHeroDuration(context, totalReadTime),
                        modifier = Modifier.weight(1f)
                    )
                    QuietHeroStat(
                        label = stringResource(R.string.rr_ach_stat_books),
                        value = stringResource(R.string.rr_ach_stat_books_value, bookCount),
                        modifier = Modifier.weight(1f)
                    )
                    QuietHeroStat(
                        label = stringResource(R.string.rr_ach_stat_streak),
                        value = stringResource(R.string.rr_ach_stat_streak_value, currentStreak),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuietHeroStat(
    modifier: Modifier = Modifier,
    label: String,
    value: String
) {
    Column(
        modifier = modifier.padding(horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = readRecordSecondaryTextColor(),
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MetricGrid(metrics: List<AchievementMetric>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = readRecordCardContainerColor(),
        border = readRecordCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            metrics.chunked(2).forEach { rowMetrics ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    rowMetrics.forEach { metric ->
                        CompactMetric(metric = metric, modifier = Modifier.weight(1f))
                    }
                    if (rowMetrics.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactMetric(
    modifier: Modifier = Modifier,
    metric: AchievementMetric
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(9.dp),
            color = adaptiveIconContainerColor(MaterialTheme.colorScheme.primary)
        ) {
            Icon(
                imageVector = metric.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(7.dp)
                    .size(18.dp)
            )
        }
        Spacer(modifier = Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = metric.label,
                style = MaterialTheme.typography.labelSmall,
                color = readRecordSecondaryTextColor(),
                maxLines = 1
            )
            Text(
                text = metric.value,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = readRecordCardContainerColor(),
        border = readRecordCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SectionHeader(title = title, subtitle = subtitle)
            content()
        }
    }
}

@Composable
private fun SectionHeader(
    title: String,
    subtitle: String
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = readRecordSecondaryTextColor()
        )
    }
}

@Composable
private fun MilestoneRow(milestone: Milestone) {
    val unlockedColor = MaterialTheme.colorScheme.primary
    val lockedColor = readRecordSecondaryTextColor()
    val progress = milestone.progress

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = if (milestone.unlocked) {
                adaptiveIconContainerColor(MaterialTheme.colorScheme.primary)
            } else {
                adaptiveIconContainerColor(readRecordSecondaryTextColor(), subdued = true)
            },
            border = BorderStroke(
                1.dp,
                adaptiveIconContainerBorderColor(
                    accent = if (milestone.unlocked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        readRecordSecondaryTextColor()
                    },
                    subdued = !milestone.unlocked
                )
            )
        ) {
            Icon(
                imageVector = milestone.icon,
                contentDescription = null,
                tint = if (milestone.unlocked) unlockedColor else lockedColor,
                modifier = Modifier
                    .padding(9.dp)
                    .size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = milestone.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (milestone.unlocked) {
                        stringResource(R.string.rr_ach_unlocked)
                    } else {
                        stringResource(
                            R.string.rr_ach_progress_value,
                            milestone.current,
                            milestone.target
                        )
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (milestone.unlocked) unlockedColor else lockedColor
                )
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(5.dp)),
                color = if (milestone.unlocked) unlockedColor else MaterialTheme.colorScheme.secondary,
                trackColor = achievementTrackColor()
            )
        }
    }
}

@Composable
private fun HighlightRow(highlight: Highlight) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = adaptiveIconContainerColor(MaterialTheme.colorScheme.secondary)
        ) {
            Icon(
                imageVector = highlight.icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier
                    .padding(9.dp)
                    .size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = highlight.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = highlight.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = readRecordSecondaryTextColor()
            )
        }
    }
}

@Composable
private fun TopBookRow(record: ReadRecord) {
    val context = LocalContext.current
    val unknownAuthor = stringResource(R.string.rr_unknown_author)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = readRecordCardContainerColor(),
        border = readRecordCardBorder()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = adaptiveIconContainerColor(MaterialTheme.colorScheme.primary)
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(8.dp)
                        .size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = record.bookName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = record.bookAuthor.ifBlank { unknownAuthor },
                    style = MaterialTheme.typography.bodySmall,
                    color = readRecordSecondaryTextColor(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = formatReadDuration(context, record.readTime),
                style = MaterialTheme.typography.labelLarge,
                color = achievementAccentColor(),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

private fun calculateAchievementLevel(context: Context, totalReadTime: Long): AchievementLevel {
    val totalHours = (totalReadTime / 3_600_000L).toInt()
    val level = (totalHours / 10 + 1).coerceAtLeast(1)
    val currentLevelHours = (level - 1) * 10
    val nextLevelHours = level * 10
    val progress = ((totalHours - currentLevelHours).toFloat() / 10f).coerceIn(0f, 1f)
    val title = when {
        level >= 30 -> context.getString(R.string.rr_ach_level_title_30)
        level >= 18 -> context.getString(R.string.rr_ach_level_title_18)
        level >= 10 -> context.getString(R.string.rr_ach_level_title_10)
        level >= 5 -> context.getString(R.string.rr_ach_level_title_5)
        else -> context.getString(R.string.rr_ach_level_title_1)
    }
    val caption = when {
        level >= 30 -> context.getString(R.string.rr_ach_level_caption_30)
        level >= 18 -> context.getString(R.string.rr_ach_level_caption_18)
        level >= 10 -> context.getString(R.string.rr_ach_level_caption_10)
        level >= 5 -> context.getString(R.string.rr_ach_level_caption_5)
        else -> context.getString(R.string.rr_ach_level_caption_1)
    }
    val nextHint = context.getString(
        R.string.rr_ach_next_level_hint,
        level + 1,
        (nextLevelHours - totalHours).coerceAtLeast(0)
    )
    return AchievementLevel(level, title, caption, progress, nextHint)
}

private fun formatHeroDuration(context: Context, durationMs: Long): String {
    val totalMinutes = durationMs / 60_000L
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    val minuteStr = context.getString(R.string.rr_minutes)
    return when {
        hours > 0 && minutes > 0 -> "${hours}h${minutes}m"
        hours > 0 -> "${hours}h"
        minutes > 0 -> "$minutes$minuteStr"
        else -> "0$minuteStr"
    }
}

@Composable
private fun achievementAccentColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.background
    val isDarkMode = background.luminance() < 0.35f
    return when {
        isDarkMode && primary.luminance() < 0.28f -> lerp(primary, Color.White, 0.32f)
        !isDarkMode && primary.luminance() > 0.72f -> lerp(primary, Color.Black, 0.32f)
        else -> primary
    }
}

@Composable
private fun achievementInsetColor(): Color {
    val card = readRecordCardContainerColor()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val isDarkCard = card.luminance() < 0.35f
    val amount = if (isDarkCard) 0.16f else 0.055f
    return lerp(card, onSurface, amount)
}

@Composable
private fun achievementTrackColor(): Color {
    val inset = achievementInsetColor()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val amount = if (inset.luminance() < 0.35f) 0.22f else 0.1f
    return lerp(inset, onSurface, amount)
}

@Composable
private fun adaptiveIconContainerColor(
    accent: Color,
    subdued: Boolean = false
): Color {
    val surface = readRecordCardContainerColor()
    val isLightAccent = accent.luminance() > 0.62f
    val isDarkSurface = surface.luminance() < 0.35f
    val target = when {
        isDarkSurface -> Color.White
        isLightAccent -> Color.Black
        else -> Color.White
    }
    val amount = if (subdued) {
        if (isDarkSurface) {
            0.1f
        } else if (isLightAccent) {
            0.12f
        } else {
            0.05f
        }
    } else {
        if (isDarkSurface) {
            0.18f
        } else if (isLightAccent) {
            0.24f
        } else {
            0.09f
        }
    }
    return lerp(surface, target, amount)
}

@Composable
private fun adaptiveIconContainerBorderColor(
    accent: Color,
    subdued: Boolean = false
): Color {
    val container = adaptiveIconContainerColor(accent, subdued)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val isDarkContainer = container.luminance() < 0.35f
    return lerp(container, onSurface, if (isDarkContainer) 0.2f else 0.14f)
        .copy(alpha = if (subdued) 0.26f else 0.38f)
}

private fun calculateLongestStreak(activeDates: Set<LocalDate>): Int {
    if (activeDates.isEmpty()) return 0
    val dates = activeDates.sorted()
    var longest = 1
    var current = 1
    for (index in 1 until dates.size) {
        current = if (dates[index] == dates[index - 1].plusDays(1)) {
            current + 1
        } else {
            1
        }
        longest = maxOf(longest, current)
    }
    return longest
}

private fun calculateCurrentStreak(activeDates: Set<LocalDate>): Int {
    if (activeDates.isEmpty()) return 0
    var date = LocalDate.now()
    if (!activeDates.contains(date)) {
        date = date.minusDays(1)
        if (!activeDates.contains(date)) return 0
    }
    var streak = 0
    while (activeDates.contains(date)) {
        streak++
        date = date.minusDays(1)
    }
    return streak
}

private fun buildMilestones(
    context: Context,
    state: ReadRecordUiState,
    longestStreak: Int
): List<Milestone> {
    val totalHours = (state.totalReadTime / 3_600_000L).toInt()
    val bookCount = state.latestRecords.size
    val activeDays = (state.dailyReadTimes.keys + state.dailyReadCounts.keys).count { date ->
        (state.dailyReadTimes[date] ?: 0L) > 0L || (state.dailyReadCounts[date] ?: 0) > 0
    }

    return listOf(
        Milestone(context.getString(R.string.rr_ach_milestone_first), Icons.Default.AutoAwesome, current = totalHours, target = 1),
        Milestone(context.getString(R.string.rr_ach_milestone_10h), Icons.Default.Schedule, current = totalHours, target = 10),
        Milestone(context.getString(R.string.rr_ach_milestone_100h), Icons.Default.MilitaryTech, current = totalHours, target = 100),
        Milestone(context.getString(R.string.rr_ach_milestone_10books), Icons.Default.MenuBook, current = bookCount, target = 10),
        Milestone(context.getString(R.string.rr_ach_milestone_30days), Icons.Default.CalendarMonth, current = activeDays, target = 30),
        Milestone(context.getString(R.string.rr_ach_milestone_7streak), Icons.Default.LocalFireDepartment, current = longestStreak, target = 7)
    )
}

private fun buildHighlights(
    context: Context,
    state: ReadRecordUiState,
    bestReadDay: Map.Entry<LocalDate, Long>?,
    longestStreak: Int
): List<Highlight> {
    val bestBook = state.readTimeRecords.firstOrNull()
    val latestBook = state.latestRecords.firstOrNull()
    val formatter = DateTimeFormatter.ofPattern(context.getString(R.string.rr_ach_date_pattern))

    return listOfNotNull(
        bestReadDay?.let {
            Highlight(
                title = context.getString(R.string.rr_ach_highlight_best_day),
                subtitle = context.getString(
                    R.string.rr_ach_highlight_best_day_sub,
                    it.key.format(formatter),
                    formatReadDuration(context, it.value)
                ),
                icon = Icons.Default.TrendingUp
            )
        },
        bestBook?.let {
            Highlight(
                title = context.getString(R.string.rr_ach_top_books_title),
                subtitle = context.getString(
                    R.string.rr_ach_highlight_top_book_sub,
                    it.bookName,
                    formatReadDuration(context, it.readTime)
                ),
                icon = Icons.Default.MenuBook
            )
        },
        latestBook?.let {
            Highlight(
                title = context.getString(R.string.rr_ach_highlight_latest_book),
                subtitle = context.getString(R.string.rr_ach_highlight_book_format, it.bookName),
                icon = Icons.Default.Timeline
            )
        },
        Highlight(
            title = context.getString(R.string.rr_ach_highlight_streak),
            subtitle = context.getString(R.string.rr_ach_highlight_streak_sub, longestStreak),
            icon = Icons.Default.LocalFireDepartment
        )
    )
}

private data class AchievementLevel(
    val level: Int,
    val title: String,
    val caption: String,
    val progressToNext: Float,
    val nextHint: String
)

private data class AchievementMetric(
    val label: String,
    val value: String,
    val icon: ImageVector
)

private data class Milestone(
    val title: String,
    val icon: ImageVector,
    val current: Int,
    val target: Int
) {
    val unlocked: Boolean = current >= target
    val progress: Float = (current.toFloat() / target.toFloat()).coerceIn(0f, 1f)
}

private data class Highlight(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)
