package io.legado.app.domain.gateway

import io.legado.app.help.book.CacheQualityFailure
import io.legado.app.help.book.CacheQualityIssue
import io.legado.app.help.book.CacheQualityReport
import io.legado.app.help.book.CacheQualitySettings
import kotlinx.coroutines.flow.Flow

/** 质量检查页面只操作报告与规则，正文读取、删除和缓存入队由数据层完成。 */
interface CacheQualityGateway {
    fun observeReport(): Flow<CacheQualityReport>
    suspend fun settings(): CacheQualitySettings
    suspend fun saveSettings(settings: CacheQualitySettings)
    /** 按用户在报告中看到的设置重查，不在检查中途切换清理方式。 */
    suspend fun check(bookUrls: Set<String>, settings: CacheQualitySettings)
    suspend fun delete(issues: List<CacheQualityIssue>): Int
    suspend fun retry(failure: CacheQualityFailure): Int
}
