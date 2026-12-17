package io.legado.app.base

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.annotation.CallSuper
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.utils.LogUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlin.coroutines.CoroutineContext
import android.provider.Settings
import androidx.annotation.RequiresApi

abstract class BaseService : LifecycleService() {

    private val simpleName = this::class.simpleName.toString()
    private var isForeground = false

    /**
     * 本服务当前是否真的处在「前台」状态。
     *
     * 子类据此判断 [onStartCommand] 之后还能不能继续干活：被系统拒绝进前台时，
     * 基类会立刻 `stopSelfResult`，此时继续执行只会让工作跑到一半被掐掉。
     */
    protected val isForegroundStarted: Boolean
        get() = isForeground

    fun <T> execute(
        scope: CoroutineScope = lifecycleScope,
        context: CoroutineContext = Dispatchers.IO,
        start: CoroutineStart = CoroutineStart.DEFAULT,
        executeContext: CoroutineContext = Dispatchers.Main,
        semaphore: Semaphore? = null,
        block: suspend CoroutineScope.() -> T
    ) = Coroutine.async(scope, context, start, executeContext, semaphore, block)

    @CallSuper
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LogUtils.d(simpleName) {
            "onStartCommand $intent ${intent?.toUri(0)}"
        }
        if (!isForeground) {
            if (!tryStartForegroundNotification()) {
                // 系统拒绝我们进前台：立刻自我了断比带着「服务已在跑」的错觉活下去安全。
                // 调用方（闹钟接收器）看到 START_NOT_STICKY 会走自己的兜底路径。
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            isForeground = true
        }
        return super.onStartCommand(intent, flags, startId)
    }

    @CallSuper
    override fun onCreate() {
        super.onCreate()
        LifecycleHelp.onServiceCreate(this)
        // 这里也必须走保护层：onCreate 里的 startForeground 被拒同样会崩进程，
        // 而且此时 onStartCommand 还没进来，比后者更早、更没痕迹。
        if (tryStartForegroundNotification()) {
            isForeground = true
        }
        checkPermission()
    }

    /** 有独立前台下载任务的服务可继续监控，其他服务保持划走即停的行为。 */
    protected open val stopOnTaskRemoved: Boolean get() = true

    @CallSuper
    override fun onTaskRemoved(rootIntent: Intent?) {
        LogUtils.d(simpleName, "onTaskRemoved")
        super.onTaskRemoved(rootIntent)
        if (stopOnTaskRemoved) stopSelf()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    @CallSuper
    override fun onDestroy() {
        super.onDestroy()
        LifecycleHelp.onServiceDestroy(this)
    }

    @CallSuper
    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        LogUtils.d(simpleName, "onTimeout startId:$startId fgsType:$fgsType")
        stopSelf()
    }

    /**
     * 开启前台服务并发送通知
     */
    open fun startForegroundNotification() {

    }

    /**
     * 尝试进前台。**绝不把 [startForeground] 的失败抛给调用方。**
     *
     * Android 12 起，后台启动前台服务会被系统拒绝并抛
     * [android.app.ForegroundServiceStartNotAllowedException]。定时任务的闹钟
     * 恰好就是「从后台启动前台服务」这种最容易被拒的场景，而旧实现是直接调用
     * [startForegroundNotification]，异常会一路抛到 `onStartCommand` 之外，
     * 进程当场崩溃 —— 用户看到的是「任务没有执行」，日志里甚至连一条记录都没有
     * （进程已经死了，写日志的线程也没了）。
     *
     * @return 是否成功进入前台。false 表示系统不让我们进，调用方应尽快结束本条命令。
     */
    private fun tryStartForegroundNotification(): Boolean {
        return runCatching {
            startForegroundNotification()
        }.fold(
            onSuccess = { true },
            onFailure = { error ->
                if (!isForegroundStartDenied(error)) {
                    throw error
                }
                LogUtils.e(
                    simpleName,
                    "startForegroundNotification denied: ${error.localizedMessage}"
                )
                onForegroundStartDenied(error)
                false
            }
        )
    }

    /**
     * 前台服务启动被拒时的诊断钩子。
     *
     * 基类**已经**处理好「拒绝之后不崩、尽快停服」这件事了，子类实现它只是为了记日志，
     * 不要在这里尝试再次 startForeground，也不要改变服务的生死。
     */
    protected open fun onForegroundStartDenied(error: Throwable) = Unit

    /**
     * 判断异常是不是「系统不允许后台启动前台服务」。
     *
     * 分三层匹配：直接类型、`cause` 类型、类名。第三层是为了兼容被 ROM 或中间层
     * 包装过的情况 —— 这类异常在各家 ROM 上被包一层的概率并不低，
     * 只认类型会让本该降级的路径重新变成崩溃。
     */
    private fun isForegroundStartDenied(error: Throwable): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            error is ForegroundServiceStartNotAllowedException
        ) {
            return true
        }
        val cause = error.cause
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            cause is ForegroundServiceStartNotAllowedException
        ) {
            return true
        }
        val className = error.javaClass.name
        val causeName = cause?.javaClass?.name.orEmpty()
        return className.contains("ForegroundServiceStartNotAllowedException") ||
            causeName.contains("ForegroundServiceStartNotAllowedException")
    }

    /**
     * 检测通知权限和后台权限
     */
    private fun checkPermission() {
        PermissionsCompat.Builder()
            .addPermissions(Permissions.POST_NOTIFICATIONS)
            .rationale(R.string.notification_permission_rationale)
            .onGranted {
                if (lifecycleScope.isActive && !isForeground) {
                    // 与 onCreate/onStartCommand 同一条保护链路：这个回调发生在用户
                    // 授权之后，服务可能已经不处于「允许启动前台服务」的窗口里了。
                    if (tryStartForegroundNotification()) {
                        isForeground = true
                    }
                }
            }
            .request()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PermissionsCompat.Builder()
                .addPermissions(Permissions.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .rationale(R.string.ignore_battery_permission_rationale)
                .request()
        }
    }
    /**
     * 检测悬浮窗权限
     */
    fun checkFloatPermission() {
        PermissionsCompat.Builder()
            .addPermissions(Permissions.SYSTEM_ALERT_WINDOW)
            .rationale(R.string.float_permission_rationale)
            .request()
    }
}
