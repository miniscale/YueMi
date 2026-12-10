package io.legado.app.lib.permission

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.net.toUri
import io.legado.app.R
import io.legado.app.constant.AppLog
import java.util.concurrent.CancellationException

/** 权限页面只处理 Intent 指定的请求，系统交互重建后由 ActivityResultRegistry 接续。 */
class PermissionActivity : AppCompatActivity() {
    private var rationaleDialog: AlertDialog? = null
    private var launched = false
    private val requestId: String get() = intent.getStringExtra(KEY_REQUEST_ID).orEmpty()
    private val request: Request? get() = RequestManager.current(requestId)
    private val requestType: Int get() = intent.getIntExtra(KEY_INPUT_REQUEST_TYPE, Request.TYPE_REQUEST_PERMISSION)

    private val settingsResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        complete()
    }
    private val permissionsResult = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (request == null) {
            finish()
        } else if (result.isNotEmpty() && result.values.all { it }) {
            complete()
        } else {
            launchSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null)))
        }
    }
    private val notificationResult = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (request == null) finish()
        else if (granted) complete()
        else launchNotificationSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (request == null) {
            finish()
            return
        }
        launched = savedInstanceState?.getBoolean(KEY_LAUNCHED) ?: false
        onBackPressedDispatcher.addCallback(this) { finish() }
        // 已经拉起的系统页面由注册表投递结果，不能再次显示说明或重复授权。
        if (launched) return
        val permissions = intent.getStringArrayExtra(KEY_INPUT_PERMISSIONS)
        val rationale = intent.getStringExtra(KEY_RATIONALE)
        if (permissions.isNullOrEmpty() || rationale.isNullOrEmpty() || permissions.any { denyCount(it) > 5 }) {
            finish()
            return
        }
        rationaleDialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_title)
            .setMessage(rationale)
            .setPositiveButton(R.string.dialog_setting) { _, _ -> launchPermission(permissions) }
            .setNegativeButton(R.string.dialog_cancel) { _, _ ->
                permissions.forEach { permission ->
                    val prefs = getSharedPreferences("permission_deny_count", MODE_PRIVATE)
                    prefs.edit { putInt(permission, prefs.getInt(permission, 0) + 1) }
                }
                cancelDenied(permissions)
            }
            .setOnCancelListener { cancelDenied(permissions) }
            .show()
    }

    @SuppressLint("BatteryLife")
    private fun launchPermission(permissions: Array<String>) {
        if (request == null) { finish(); return }
        launched = true
        try {
            when (requestType) {
                Request.TYPE_REQUEST_PERMISSION -> permissionsResult.launch(permissions)
                Request.TYPE_REQUEST_NOTIFICATIONS -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notificationResult.launch(Permissions.POST_NOTIFICATIONS)
                    } else launchNotificationSettings()
                }
                Request.TYPE_MANAGE_ALL_FILES_ACCESS -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        launchSettings(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            "package:$packageName".toUri()))
                    } else complete()
                }
                Request.TYPE_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS -> launchSettings(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
                Request.TYPE_SYSTEM_ALERT_WINDOW -> launchSettings(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()))
                else -> launchSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)))
            }
        } catch (e: Exception) { fail(e) }
    }

    private fun launchNotificationSettings() {
        launchSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun launchSettings(settings: Intent) {
        if (request == null) { finish(); return }
        launched = true
        try { settingsResult.launch(settings) } catch (e: Exception) { fail(e) }
    }

    private fun complete() {
        request?.onSettingActivityResult()
        finish()
    }

    private fun cancelDenied(permissions: Array<String>) {
        request?.onRequestPermissionsResult(permissions, IntArray(0))
        finish()
    }

    private fun fail(error: Exception) {
        AppLog.put("权限请求失败", error, true)
        request?.onError(error)
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_LAUNCHED, launched)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        rationaleDialog?.setOnCancelListener(null)
        rationaleDialog?.dismiss()
        rationaleDialog = null
        // 配置重建保留队首；真正终止才取消，进程死亡则内存队列自然消失。
        if (!isChangingConfigurations && isFinishing) cancelRequest()
        super.onDestroy()
    }

    private fun cancelRequest() {
        request?.onError(CancellationException("权限请求已取消"))
    }

    override fun finish() {
        cancelRequest()
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun denyCount(permission: String): Int =
        getSharedPreferences("permission_deny_count", MODE_PRIVATE).getInt(permission, 0)

    companion object {
        private const val KEY_LAUNCHED = "permission_interaction_launched"
        const val KEY_REQUEST_ID = "KEY_REQUEST_ID"
        const val KEY_RATIONALE = "KEY_RATIONALE"
        const val KEY_INPUT_REQUEST_TYPE = "KEY_INPUT_REQUEST_TYPE"
        const val KEY_INPUT_PERMISSIONS_CODE = "KEY_INPUT_PERMISSIONS_CODE"
        const val KEY_INPUT_PERMISSIONS = "KEY_INPUT_PERMISSIONS"
    }
}
