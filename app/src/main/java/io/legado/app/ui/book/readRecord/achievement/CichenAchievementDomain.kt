package io.legado.app.ui.book.readRecord.achievement

/**
 * Reading level domain model. It has no Android or Compose dependency, so boundary rules can be
 * checked independently of the screen. Level is Long and continues above the final title.
 */
internal const val CICHEN_LEVEL_DURATION_MILLIS = 36_000_000L
internal const val CICHEN_HIGHEST_TITLE_LEVEL = 900L

internal val CICHEN_TIER_MIN_LEVELS = listOf(
    1L, 3L, 6L, 10L, 16L, 24L, 34L, 46L, 60L, 80L, 100L,
    130L, 170L, 220L, 280L, 350L, 430L, 520L, 620L, 750L, 900L
)

internal data class CichenTierSpec(
    val minimumLevel: Long,
    val titleKey: String,
    val captionKey: String,
)

internal val CICHEN_TIER_SPECS = CICHEN_TIER_MIN_LEVELS.map { minimumLevel ->
    CichenTierSpec(
        minimumLevel = minimumLevel,
        titleKey = "rr_cichen_tier_${minimumLevel}_title",
        captionKey = "rr_cichen_tier_${minimumLevel}_caption",
    )
}

internal data class CichenAchievementProgress(
    val level: Long,
    val currentTier: CichenTierSpec,
    val nextTier: CichenTierSpec?,
    val progress: Float,
    val millisToNextLevel: Long,
    val nextLevel: Long,
)

/**
 * Converts accumulated milliseconds without narrowing to Int or capping the numeric level.
 * Level 900 selects the highest title; level 901 and beyond still remain valid levels.
 */
internal fun calculateCichenProgress(totalReadTime: Long): CichenAchievementProgress {
    val safeMillis = totalReadTime.coerceAtLeast(0L)
    val level = safeMillis / CICHEN_LEVEL_DURATION_MILLIS + 1L
    val remainder = safeMillis % CICHEN_LEVEL_DURATION_MILLIS
    val currentTier = CICHEN_TIER_SPECS.lastOrNull { it.minimumLevel <= level }
        ?: CICHEN_TIER_SPECS.first()
    val nextTierMinimumLevel = CICHEN_TIER_SPECS
        .firstOrNull { it.minimumLevel > level }
        ?.minimumLevel
    val nextTier = nextTierMinimumLevel?.let { minimum ->
        CICHEN_TIER_SPECS.firstOrNull { it.minimumLevel == minimum }
    }
    val millisToNextLevel = CICHEN_LEVEL_DURATION_MILLIS - remainder
    return CichenAchievementProgress(
        level = level,
        currentTier = currentTier,
        nextTier = nextTier,
        progress = (remainder.toDouble() / CICHEN_LEVEL_DURATION_MILLIS.toDouble())
            .toFloat()
            .coerceIn(0f, 1f),
        millisToNextLevel = millisToNextLevel,
        nextLevel = level + 1L,
    )
}