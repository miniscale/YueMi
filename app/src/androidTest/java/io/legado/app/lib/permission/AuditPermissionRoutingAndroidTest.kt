package io.legado.app.lib.permission

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** 只读真实系统授权并验证回调清理，不授予/撤销用户权限、不启动设置页面。 */
class AuditPermissionRoutingAndroidTest {
    @Test
    fun actualDeviceAuthorizationMatchesRequestClassificationAndClearKeepsNewOwner() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previous = RequestPlugins.sRequestCallback
        val first = Request()
        val second = Request()
        try {
            val checks = listOf(
                Manifest.permission.INTERNET to (ContextCompat.checkSelfPermission(context, Manifest.permission.INTERNET) == PackageManager.PERMISSION_GRANTED),
                Permissions.POST_NOTIFICATIONS to NotificationManagerCompat.from(context).areNotificationsEnabled(),
                Permissions.SYSTEM_ALERT_WINDOW to Settings.canDrawOverlays(context),
            )
            for ((permission, allowed) in checks) {
                assertEquals(permission, !allowed, first.getDeniedPermissions(arrayOf(permission)) != null)
            }
            RequestPlugins.setOnRequestPermissionsCallback(first)
            RequestPlugins.setOnRequestPermissionsCallback(second)
            first.clear()
            assertSame(second, RequestPlugins.sRequestCallback)
            second.clear()
            assertNull(RequestPlugins.sRequestCallback)
            assertEquals(2, Request.TYPE_REQUEST_SETTING)
        } finally { RequestPlugins.sRequestCallback = previous }
    }
}
