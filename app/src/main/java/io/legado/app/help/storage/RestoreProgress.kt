package io.legado.app.help.storage

/**
 * 一次恢复的实际进度。可计量时以已结束的流程阶段为单位，不代表字节或耗时比例。
 *
 * [total] 小于等于零表示下载、复制、解密、解压等尚无可计量总量的过程；此时 [percent] 为 null。
 * [stage] 已本地化，可包含换行后的当前条目说明。失败与取消不会产生完成阶段。
 */
data class RestoreProgress(
    val stage: String,
    val completed: Int,
    val total: Int,
) {
    val percent: Int?
        get() = if (total > 0) {
            (completed.coerceIn(0, total).toLong() * 100L / total).toInt()
        } else {
            null
        }
}

/** 仅在单次 executeRestore 内创建；检查取消后才允许派发和递增。 */
internal class RestoreProgressReporter(
    private val listener: ((RestoreProgress) -> Unit)?,
    private val checkActive: () -> Unit,
) {
    private val total = 8
    private var completed = 0
    private var stage = ""

    fun beginStage(stage: String) {
        checkActive()
        this.stage = stage
        emit(stage)
    }

    fun detail(item: String) {
        checkActive()
        emit(if (item.isBlank()) stage else "$stage\n$item")
    }

    fun completeStage() {
        checkActive()
        check(completed < total)
        completed++
        emit(stage)
    }

    private fun emit(message: String) {
        listener?.invoke(RestoreProgress(message, completed, total))
    }
}
