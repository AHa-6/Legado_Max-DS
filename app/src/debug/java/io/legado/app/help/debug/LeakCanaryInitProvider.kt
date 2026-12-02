package io.legado.app.help.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri

/**
 * debug 构建专用的 LeakCanary 初始化入口。
 *
 * ## 为什么用 ContentProvider 而不直接在 App.onCreate 调
 *
 * `LeakCanaryLogBridge` 依赖 `leakcanary` / `shark` 的类，而这两个依赖是
 * `debugImplementation` —— release 变体根本没有它们。
 * 若在 `App.onCreate`（main 源集，release 也编译）里直接引用，
 * release 编译会报 `Unresolved reference: LeakCanary`。
 *
 * 用「只存在于 debug 源集的组件」承载这段逻辑，release 变体里既没有这个类，
 * 也没有对应的 manifest 声明，自然编译与运行都不受影响。
 *
 * ## 为什么是 ContentProvider 而不是 Application 子类
 *
 * 本工程只有一个 `App`，没有按变体拆 Application。
 * ContentProvider 由系统在 `Application.onCreate` **之前**自动实例化，
 * 无需任何 Activity 启动即可生效，也不会引入新依赖（AndroidX Startup 也没引入）。
 * 它本身不做任何 IPC：`query`/`insert` 等全部返回空或不支持。
 *
 * ## 时机
 *
 * 系统在 `Application.onCreate()` 之前调用 `ContentProvider.onCreate()`。
 * LeakCanary 自身的初始化由它的 `AppWatcherInstaller` 完成，
 * 这里只负责**追加**一个分析结果监听器；两者互不依赖。
 */
class LeakCanaryInitProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        runCatching { LeakCanaryLogBridge.install() }
        // 永远返回 true：初始化失败不应让整个进程启动失败
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}