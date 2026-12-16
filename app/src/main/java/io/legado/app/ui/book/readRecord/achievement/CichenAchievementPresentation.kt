package io.legado.app.ui.book.readRecord.achievement

import android.content.Context
import io.legado.app.R

/** Maps domain keys to Android resources while keeping the domain model resource-free. */
internal fun cichenTierTitleRes(minimumLevel: Long): Int = when (minimumLevel) {
    1L -> R.string.rr_cichen_tier_1_title
    3L -> R.string.rr_cichen_tier_3_title
    6L -> R.string.rr_cichen_tier_6_title
    10L -> R.string.rr_cichen_tier_10_title
    16L -> R.string.rr_cichen_tier_16_title
    24L -> R.string.rr_cichen_tier_24_title
    34L -> R.string.rr_cichen_tier_34_title
    46L -> R.string.rr_cichen_tier_46_title
    60L -> R.string.rr_cichen_tier_60_title
    80L -> R.string.rr_cichen_tier_80_title
    100L -> R.string.rr_cichen_tier_100_title
    130L -> R.string.rr_cichen_tier_130_title
    170L -> R.string.rr_cichen_tier_170_title
    220L -> R.string.rr_cichen_tier_220_title
    280L -> R.string.rr_cichen_tier_280_title
    350L -> R.string.rr_cichen_tier_350_title
    430L -> R.string.rr_cichen_tier_430_title
    520L -> R.string.rr_cichen_tier_520_title
    620L -> R.string.rr_cichen_tier_620_title
    750L -> R.string.rr_cichen_tier_750_title
    else -> R.string.rr_cichen_tier_900_title
}

internal fun cichenTierCaptionRes(minimumLevel: Long): Int = when (minimumLevel) {
    1L -> R.string.rr_feedback_tier_1_caption
    3L -> R.string.rr_feedback_tier_3_caption
    6L -> R.string.rr_feedback_tier_6_caption
    10L -> R.string.rr_feedback_tier_10_caption
    16L -> R.string.rr_feedback_tier_16_caption
    24L -> R.string.rr_feedback_tier_24_caption
    34L -> R.string.rr_feedback_tier_34_caption
    46L -> R.string.rr_feedback_tier_46_caption
    60L -> R.string.rr_feedback_tier_60_caption
    80L -> R.string.rr_feedback_tier_80_caption
    100L -> R.string.rr_feedback_tier_100_caption
    130L -> R.string.rr_feedback_tier_130_caption
    170L -> R.string.rr_feedback_tier_170_caption
    220L -> R.string.rr_feedback_tier_220_caption
    280L -> R.string.rr_feedback_tier_280_caption
    350L -> R.string.rr_feedback_tier_350_caption
    430L -> R.string.rr_feedback_tier_430_caption
    520L -> R.string.rr_feedback_tier_520_caption
    620L -> R.string.rr_feedback_tier_620_caption
    750L -> R.string.rr_feedback_tier_750_caption
    else -> R.string.rr_feedback_tier_900_caption
}

/**
 * Formats a duration using existing localized read-record units. The optional ceiling is only
 * used for a remaining-time hint, so a non-zero sub-second remainder never displays as zero.
 */
internal fun formatCichenDuration(
    context: Context,
    durationMillis: Long,
    roundUpSeconds: Boolean = false,
): String {
    val safeMillis = durationMillis.coerceAtLeast(0L)
    val wholeSeconds = safeMillis / 1000L
    val totalSeconds = wholeSeconds + if (roundUpSeconds && safeMillis % 1000L != 0L) 1L else 0L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return when {
        hours > 0L -> {
            val hourUnit = context.getString(
                if (hours == 1L) R.string.rr_hour else R.string.rr_hours
            )
            if (minutes > 0L) {
                val minuteUnit = context.getString(
                    if (minutes == 1L) R.string.rr_minute else R.string.rr_minutes
                )
                "$hours$hourUnit$minutes$minuteUnit"
            } else {
                "$hours$hourUnit"
            }
        }
        minutes > 0L -> {
            val minuteUnit = context.getString(
                if (minutes == 1L) R.string.rr_minute else R.string.rr_minutes
            )
            "$minutes$minuteUnit"
        }
        seconds > 0L -> {
            val secondUnit = context.getString(
                if (seconds == 1L) R.string.rr_second else R.string.rr_seconds
            )
            "$seconds$secondUnit"
        }
        else -> context.getString(R.string.rr_cichen_duration_zero)
    }
}

/** Reference summary keeps total hours (no day rollover) and includes the zero-minute suffix. */
internal fun formatCichenSummaryDuration(context: Context, durationMillis: Long): String {
    val minutes = durationMillis.coerceAtLeast(0L) / 60_000L
    return if (minutes >= 60L) {
        context.getString(R.string.rr_feedback_hours_minutes, minutes / 60L, minutes % 60L)
    } else {
        context.getString(R.string.rr_feedback_hero_minutes, minutes)
    }
}

/** Reference hero format; only the remaining-time hint rounds a non-zero minute upward. */
internal fun formatCichenHeroDuration(
    context: Context,
    durationMillis: Long,
    roundUpMinutes: Boolean = false,
): String {
    val safeMillis = durationMillis.coerceAtLeast(0L)
    val minutes = safeMillis / 60_000L + if (roundUpMinutes && safeMillis % 60_000L != 0L) 1L else 0L
    val hours = minutes / 60L
    return when {
        hours > 0L && minutes % 60L > 0L -> context.getString(R.string.rr_feedback_hero_hours_minutes, hours, minutes % 60L)
        hours > 0L -> context.getString(R.string.rr_feedback_hero_hours, hours)
        else -> context.getString(R.string.rr_feedback_hero_minutes, minutes)
    }
}
