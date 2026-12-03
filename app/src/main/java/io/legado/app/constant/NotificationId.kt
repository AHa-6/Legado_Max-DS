package io.legado.app.constant

/**
 * 通知ID不能重复,统一规划通知ID
 */
@Suppress("ConstPropertyName")
object NotificationId {

    const val ReadAloudService = 101
    const val AudioPlayService = 102
    const val CacheBookService = 103
    const val ExportBookService = 104
    const val WebService = 105
    const val DownloadService = 106
    const val CheckSourceService = 107
    const val VideoPlayService = 108
    const val AutoTaskService = 109
    const val Download = 10000
    const val ExportBook = 201
    /** 定时任务 notify 动作的通知 id 基址（+ 用户 id 或内容散列，同 id 互相替换） */
    const val AutoTaskNotifyBase = 13000
    /** 定时任务 refreshToc 动作的更新通知基址（+ 书籍散列） */
    const val AutoTaskBookUpdateBase = 12000

}