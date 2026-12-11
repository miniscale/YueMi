package io.legado.app.base

import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.annotation.CallSuper
import androidx.core.app.NotificationManagerCompat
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

abstract class BaseService : LifecycleService() {

    private val simpleName = this::class.simpleName.toString()
    // 子类可能异步投递或自行处理失败，此标记只表示已请求，不代表通知已成功送达。
    private var hasRequestedForeground = false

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
        requestForegroundNotification()
        return super.onStartCommand(intent, flags, startId)
    }

    @CallSuper
    override fun onCreate() {
        super.onCreate()
        LifecycleHelp.onServiceCreate(this)
        requestForegroundNotification()
        checkPermission()
    }

    @CallSuper
    override fun onTaskRemoved(rootIntent: Intent?) {
        LogUtils.d(simpleName, "onTaskRemoved")
        super.onTaskRemoved(rootIntent)
        stopSelf()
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

    /** 普通服务命令只调度一次通知，避免音频等子类重复构建异步通知。 */
    private fun requestForegroundNotification() {
        if (!hasRequestedForeground) {
            startForegroundNotification()
            hasRequestedForeground = true
        }
    }

    /** 通知权限稍后授予时重新请求投递，不受先前请求状态限制。 */
    private fun repostForegroundNotification() {
        if (!lifecycleScope.isActive) return
        try {
            startForegroundNotification()
            hasRequestedForeground = true
        } catch (error: Exception) {
            // 配额耗尽等限制可能拒绝补投；失败不能被当作一次新的成功请求。
            LogUtils.e(simpleName, "补投前台通知失败: $error")
        }
    }

    /**
     * 检测通知权限和后台权限。后台拉起权限页可能失败，不能因此中断服务。
     */
    private fun checkPermission() {
        requestPermissionCompat {
            // 已有权限的请求也会触发 onGranted，只有原先未开启通知时才需要申请和补投。
            if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                PermissionsCompat.Builder()
                    .addPermissions(Permissions.POST_NOTIFICATIONS)
                    .rationale(R.string.notification_permission_rationale)
                    .onGranted { repostForegroundNotification() }
                    .onError { LogUtils.e(simpleName, "请求通知权限失败: $it") }
                    .request()
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            requestPermissionCompat {
                PermissionsCompat.Builder()
                    .addPermissions(Permissions.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .rationale(R.string.ignore_battery_permission_rationale)
                    .onError { LogUtils.e(simpleName, "请求后台权限失败: $it") }
                    .request()
            }
        }
    }

    private inline fun requestPermissionCompat(request: () -> Unit) {
        try {
            request()
        } catch (error: Exception) {
            LogUtils.e(simpleName, "请求权限失败: $error")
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
