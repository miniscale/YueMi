package io.legado.app.service

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.PreferKey
import io.legado.app.help.LifecycleHelp
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.permission.Permissions
import io.legado.app.lib.permission.PermissionsCompat
import io.legado.app.receiver.NetworkChangedListener
import io.legado.app.ui.mcp.McpFloatingBallWindow
import io.legado.app.utils.NetworkUtils
import io.legado.app.utils.getPrefBoolean
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.putPrefBoolean
import io.legado.app.utils.runOnUI
import io.legado.app.utils.sendToClip
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.startForegroundServiceCompat
import io.legado.app.utils.stopService
import io.legado.app.utils.toastOnUi
import io.legado.app.web.mcp.McpHttpServer
import splitties.init.appCtx
import java.io.IOException

/**
 * 用户主动开启的 MCP 前台服务，与 Web 服务共用已有令牌认证配置。
 *
 * Service 只管理通知、权限和可见状态，监听器由 MCP 专用串行 IO 队列持有。
 * 关闭或 dataSync 超时时立即失效本实例令牌，后台队列负责完成 socket 关闭；
 * 悬浮球仅提供回到应用的入口，不持锁，也不突破系统前台服务时限。
 */
class McpService : BaseService() {

    companion object {
        private const val ACTION_START = "startMcpService"
        private val listenerLifecycle by lazy { McpListenerLifecycle() }
        private var activeService: McpService? = null

        @Volatile
        var isRun = false
            private set
        @Volatile
        var isStarting = false
            private set
        @Volatile
        var hostAddress = ""
            private set
        @Volatile
        var addresses: List<String> = emptyList()
            private set

        fun start(context: Context) = startForeground(context)

        fun startForeground(context: Context) {
            context.startForegroundServiceCompat(
                Intent(context, McpService::class.java).setAction(ACTION_START),
            )
        }

        fun stop(context: Context) {
            appCtx.putPrefBoolean(PreferKey.mcpService, false)
            runOnUI { activeService?.invalidateSession() }
            context.stopService<McpService>()
        }

        /** 保留协议层调用口，请求不能复活已关闭或已超时的服务。 */
        fun serve() = Unit

        /** 更新现有实例，不通过 startService 拉起新的服务。 */
        fun refreshKeepAliveBall() {
            runOnUI { activeService?.syncKeepAliveBall() }
        }
    }

    private val listenerSession = listenerLifecycle.openSession()
    private var destroyed = false
    private var terminating = false
    private var permissionPending = false
    private var listeningPort = 1124
    private var startedActivityCount = 0
    private var notificationText = appCtx.getString(R.string.service_starting)
    private val keepAliveBall by lazy { McpFloatingBallWindow(this) }
    private val networkChangedListener by lazy { NetworkChangedListener(this) }

    private val activityLifecycleCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            startedActivityCount++
            syncKeepAliveBall()
        }

        override fun onActivityStopped(activity: Activity) {
            startedActivityCount = (startedActivityCount - 1).coerceAtLeast(0)
            syncKeepAliveBall()
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        activeService = this
        // 已经 started 的 Activity 不会补发回调，必须带入真实数量，不能压成 1。
        startedActivityCount = LifecycleHelp.startedActivitySize()
        application.registerActivityLifecycleCallbacks(activityLifecycleCallbacks)
        networkChangedListener.onNetworkChanged = {
            runOnUI {
                if (isRun && !destroyed && !terminating) refreshAddresses()
            }
        }
        networkChangedListener.register()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                // 仅用户主动启动可重新启用，系统重建和网络请求均不能复活服务。
                if (!terminating) appCtx.putPrefBoolean(PreferKey.mcpService, true)
                upMcpServer()
            }
            IntentAction.stop -> requestStop()
            "copyHostAddress" -> sendToClip(hostAddress)
            "serve" -> Unit
            else -> upMcpServer()
        }
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (AppConfig.mcpKeepAliveBall && !terminating) {
            syncKeepAliveBall()
            return
        }
        requestStop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // 必须停止 dataSync，不用网络请求或悬浮球绕过系统超时。
        requestStop()
        super.onTimeout(startId, fgsType)
    }

    override fun onDestroy() {
        appCtx.putPrefBoolean(PreferKey.mcpService, false)
        destroyed = true
        invalidateSession()
        if (activeService === this) activeService = null
        application.unregisterActivityLifecycleCallbacks(activityLifecycleCallbacks)
        networkChangedListener.unRegister()
        super.onDestroy()
    }

    private fun requestStop() {
        appCtx.putPrefBoolean(PreferKey.mcpService, false)
        invalidateSession()
        stopSelf()
    }

    /** 主线程只失效状态与令牌，实际 close 不依赖即将销毁的 lifecycleScope。 */
    private fun invalidateSession() {
        terminating = true
        listenerSession.close { it.printOnDebug() }
        isRun = false
        isStarting = false
        hostAddress = ""
        addresses = emptyList()
        keepAliveBall.hide()
        postEvent(EventBus.MCP_SERVICE, "")
    }

    private fun syncKeepAliveBall() {
        if (AppConfig.mcpKeepAliveBall && isRun && !terminating && startedActivityCount == 0) {
            keepAliveBall.show()
        } else {
            keepAliveBall.hide()
        }
    }

    private fun upMcpServer() {
        if (destroyed || terminating || !appCtx.getPrefBoolean(PreferKey.mcpService, false)) {
            stopSelf()
            return
        }
        isStarting = true
        isRun = false
        hostAddress = ""
        addresses = emptyList()
        keepAliveBall.hide()
        notificationText = getString(R.string.service_starting)
        startForegroundNotification()
        postEvent(EventBus.MCP_SERVICE, "")
        if (!ensureLocalNetworkPermission()) return
        val port = getPort()
        if (isWebServicePort(port)) {
            toastOnUi(R.string.mcp_port_invalid)
            requestStop()
            return
        }
        AppConfig.initializeWebServiceAuth()
        var newAddresses: List<String> = emptyList()
        listenerSession.start(
            create = {
                newAddresses = readAddresses(port)
                if (newAddresses.isEmpty()) {
                    throw IOException(getString(R.string.network_connection_unavailable))
                }
                val server = McpHttpServer(port)
                object : McpListenerLifecycle.Listener {
                    override fun start() = server.start()
                    override fun stop() = server.stop()
                }
            },
            onStarted = { token ->
                runOnUI {
                    if (canPublish(token)) {
                        listeningPort = port
                        publishAddresses(newAddresses)
                        isRun = true
                        isStarting = false
                        startForegroundNotification()
                        syncKeepAliveBall()
                        postEvent(EventBus.MCP_SERVICE, hostAddress)
                    }
                }
            },
            onError = { token, error ->
                error.printOnDebug()
                runOnUI {
                    if (canPublish(token)) {
                        toastOnUi(error.localizedMessage.orEmpty())
                        requestStop()
                    }
                }
            },
        )
    }

    private fun canPublish(token: Int): Boolean = !destroyed && !terminating &&
        listenerSession.isCurrent(token) && appCtx.getPrefBoolean(PreferKey.mcpService, false)

    private fun refreshAddresses() {
        val port = listeningPort
        listenerSession.execute { token ->
            try {
                val newAddresses = readAddresses(port)
                runOnUI {
                    if (isRun && canPublish(token)) {
                        publishAddresses(newAddresses)
                        startForegroundNotification()
                        postEvent(EventBus.MCP_SERVICE, hostAddress)
                    }
                }
            } catch (error: Exception) {
                error.printOnDebug()
            }
        }
    }

    private fun readAddresses(port: Int): List<String> = NetworkUtils.getLocalIPAddress().map { address ->
        getString(R.string.mcp_service_url_format, getString(R.string.http_ip, address.hostAddress, port))
    }

    private fun publishAddresses(newAddresses: List<String>) {
        addresses = newAddresses
        hostAddress = newAddresses.firstOrNull().orEmpty()
        notificationText = newAddresses.joinToString("\n").ifEmpty {
            getString(R.string.network_connection_unavailable)
        }
    }

    /** Web 服务保留 HTTP 与相邻 WebSocket 端口，脏偏好按 WebService 同规则回退。 */
    private fun isWebServicePort(port: Int): Boolean {
        val rawWebPort = AppConfig.webPort
        val webPort = if (rawWebPort in 1024..65530) rawWebPort else 1122
        return port == webPort || port == webPort + 1
    }

    private fun getPort(): Int {
        val port = AppConfig.mcpPort
        return if (port in 1024..65530) port else 1124
    }

    /** API 37 的局域网权限必须先授予，拒绝后安全停服，用户可再主动开启。 */
    private fun ensureLocalNetworkPermission(): Boolean {
        if (Build.VERSION.SDK_INT < 37) return true
        if (ContextCompat.checkSelfPermission(this, Permissions.ACCESS_LOCAL_NETWORK) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return true
        }
        if (permissionPending) return false
        permissionPending = true
        PermissionsCompat.Builder()
            .addPermissions(Permissions.ACCESS_LOCAL_NETWORK)
            .rationale(R.string.local_network_permission_rationale)
            .onGranted {
                permissionPending = false
                if (!destroyed && !terminating && appCtx.getPrefBoolean(PreferKey.mcpService, false)) {
                    upMcpServer()
                }
            }
            .onDenied {
                permissionPending = false
                if (!destroyed && !terminating) {
                    toastOnUi(R.string.local_network_permission_denied)
                    requestStop()
                }
            }
            .request()
        return false
    }

    override fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, AppConst.channelIdWeb)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSmallIcon(R.drawable.ic_web_service_noti)
            .setOngoing(true)
            .setContentTitle(getString(R.string.mcp_service))
            .setContentText(notificationText)
            .setContentIntent(servicePendingIntent<McpService>("copyHostAddress"))
            .addAction(
                R.drawable.ic_stop_black_24dp,
                getString(R.string.cancel),
                servicePendingIntent<McpService>(IntentAction.stop),
            )
            .build()
        startForeground(NotificationId.McpService, notification)
    }
}
