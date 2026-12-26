package io.legado.app.help.book

import androidx.core.content.edit
import io.legado.app.utils.defaultSharedPreferences
import splitties.init.appCtx
import java.io.File

/** 缓存任务与管理页共享同一报告文件及规则配置；文件访问由调用方切到 IO 线程。 */
object CacheQualityStore {
    private const val THRESHOLD_KEY = "cache_quality_short_threshold"
    private const val REGEX_KEY = "cache_quality_regex_rules"
    private const val AUTO_CLEAR_KEY = "cache_quality_auto_clear"
    private val reports by lazy {
        CacheQualityReportStore(File(BookHelp.cachePath, "cache_quality_report.json"))
    }

    fun observeReport() = reports.observe()
    fun snapshot() = reports.snapshot()
    fun recordFailure(failure: CacheQualityFailure) = reports.recordFailure(failure)
    fun clearFailure(bookUrl: String, chapterUrl: String) = reports.clearFailure(bookUrl, chapterUrl)
    fun checked(check: CacheQualityCheck, issues: List<CacheQualityIssue>) = reports.checked(check, issues)
    internal fun partiallyCleared(check: CacheQualityCheck, files: Set<String>) =
        reports.partiallyCleared(check, files)
    fun removeIssues(ids: Set<String>) = reports.removeIssues(ids)
    fun removeBook(bookUrl: String) = reports.removeBook(bookUrl)
    fun clear() = reports.clear()

    fun settings(): CacheQualitySettings = appCtx.defaultSharedPreferences.let { preferences ->
        CacheQualitySettings(
            shortChapterThreshold = preferences.getInt(THRESHOLD_KEY, 600).coerceAtLeast(0),
            regexRules = preferences.getString(REGEX_KEY, CacheQualitySettings.DEFAULT_REGEX_RULES)
                ?: CacheQualitySettings.DEFAULT_REGEX_RULES,
            autoClear = preferences.getBoolean(AUTO_CLEAR_KEY, false),
        )
    }

    fun saveSettings(settings: CacheQualitySettings) {
        appCtx.defaultSharedPreferences.edit {
            putInt(THRESHOLD_KEY, settings.shortChapterThreshold)
            putString(REGEX_KEY, settings.regexRules)
            putBoolean(AUTO_CLEAR_KEY, settings.autoClear)
        }
    }
}
