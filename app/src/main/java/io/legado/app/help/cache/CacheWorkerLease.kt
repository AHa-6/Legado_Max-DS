package io.legado.app.help.cache

/**
 * 一次缓存执行的生命周期凭据。
 *
 * 阅读c 里它由 `CacheCoordinator` 签发、用于判定「任务是否还有权提交结果」。
 * 本地暂无 CacheCoordinator，评论快照只需要它的身份三要素做 key 拼接
 * （见 `ReviewSnapshotManager.taskKey/leaseKey`）与结果归属判定，
 * 因此这里保留最小可用形态：字段与阅读c 一致，不引入调度器。
 *
 * @param sessionId 一次缓存会话，通常是书籍标识
 * @param taskId 会话内的任务标识，通常包含章节
 * @param generation 同一任务的第几次执行，用于区分重启后的新旧执行
 */
data class CacheWorkerLease(
    val sessionId: String,
    val taskId: String,
    val generation: Int = 0,
) {
    val key: String get() = "$sessionId/$taskId/$generation"
}