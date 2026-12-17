package io.legado.app.model

import android.content.Context
import io.legado.app.constant.IntentAction
import io.legado.app.service.DownloadService
import io.legado.app.utils.startService

object Download {

    /** 重试只传任务 ID，由服务从当前记录取得直链和校验参数。 */
    internal fun retry(context: Context, id: Long, isAppUpdate: Boolean) {
        context.startService<DownloadService> {
            action = IntentAction.start
            putExtra(if (isAppUpdate) "retryUpdateId" else "retryDownloadId", id)
        }
    }

    /**
     * 启动下载服务
     * @param context 上下文
     * @param url 下载URL
     * @param fileName 文件名
     * @param isAppUpdate 只允许应用更新入口把来源地址用作 GitHub 回退直链。
     */
    fun start(
        context: Context,
        url: String,
        fileName: String,
        sourceUrl: String? = null,
        isAppUpdate: Boolean = false,
        expectedSize: Long = 0L,
        expectedDigest: String? = null,
    ) {
        context.startService<DownloadService> {
            action = IntentAction.start
            putExtra("url", url)
            putExtra("fileName", fileName)
            putExtra("sourceUrl", sourceUrl)
            if (isAppUpdate) {
                putExtra("isAppUpdate", true)
                putExtra("apkSize", expectedSize)
                putExtra("apkDigest", expectedDigest)
            }
        }
    }

}