package io.legado.app.help.book

import com.google.gson.Gson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import java.io.File

/** 报告文件读写按同一把锁串行处理，供并行缓存回调更新；不依赖 Android 运行时。 */
internal class CacheQualityReportStore(private val file: File) {
    private val gson = Gson()
    private val changes = MutableStateFlow<CacheQualityReport?>(null)

    fun observe() = flow {
        emit(snapshot())
        emitAll(changes.filterNotNull())
    }

    @Synchronized
    fun snapshot(): CacheQualityReport {
        if (!file.isFile) return CacheQualityReport().also { changes.value = it }
        changes.value?.let { return it }
        return requireNotNull(gson.fromJson(file.readText(), CacheQualityReport::class.java))
            .also { changes.value = it }
    }

    @Synchronized
    fun recordFailure(failure: CacheQualityFailure) {
        val report = snapshot()
        write(report.copy(failures = report.failures.filterNot { it.id == failure.id } + failure))
    }

    @Synchronized
    fun clearFailure(bookUrl: String, chapterUrl: String) {
        val report = snapshot()
        val failures = report.failures.filterNot { it.bookUrl == bookUrl && it.chapterUrl == chapterUrl }
        if (failures.size != report.failures.size) write(report.copy(failures = failures))
    }

    @Synchronized
    fun checked(check: CacheQualityCheck, issues: List<CacheQualityIssue>) {
        val report = snapshot()
        write(report.copy(
            issues = report.issues.filterNot { it.bookUrl == check.bookUrl } + issues,
            checks = report.checks.filterNot { it.bookUrl == check.bookUrl } + check,
        ))
    }

    /** 单章拦截或扫描中断不代表整本已复查，不覆盖未处理的正文记录及其规则。 */
    @Synchronized
    fun partiallyCleared(check: CacheQualityCheck, files: Set<String>) {
        val report = snapshot()
        val remaining = report.issues.filter { it.bookUrl == check.bookUrl && it.fileName !in files }
        val previous = report.checks.firstOrNull { it.bookUrl == check.bookUrl }
        val partial = if (previous != null && remaining.isNotEmpty()) {
            check.copy(settings = previous.settings)
        } else check
        checked(partial, remaining)
    }

    @Synchronized
    fun removeIssues(ids: Set<String>) {
        val report = snapshot()
        write(report.copy(issues = report.issues.filterNot { it.id in ids }))
    }

    @Synchronized
    fun removeBook(bookUrl: String) {
        val report = snapshot()
        if (report.checks.none { it.bookUrl == bookUrl } &&
            report.failures.none { it.bookUrl == bookUrl }) return
        write(report.copy(
            issues = report.issues.filterNot { it.bookUrl == bookUrl },
            failures = report.failures.filterNot { it.bookUrl == bookUrl },
            checks = report.checks.filterNot { it.bookUrl == bookUrl },
        ))
    }

    @Synchronized
    fun clear() {
        check(!file.exists() || file.delete())
        changes.value = CacheQualityReport()
    }

    private fun write(report: CacheQualityReport) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeText(gson.toJson(report))
        check(temporary.renameTo(file)) { "Unable to save cache quality report" }
        changes.value = report
    }
}
