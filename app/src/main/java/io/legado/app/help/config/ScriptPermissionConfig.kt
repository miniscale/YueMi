package io.legado.app.help.config

import android.content.SharedPreferences
import androidx.core.content.edit
import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.utils.defaultSharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import splitties.init.appCtx

/**
 * 脚本能力的全局用户设置，默认允许以兼容已有书源。
 *
 * 在应用启动时安装动态查询，设置只收紧已有沙箱，不能解除强制类和成员禁令。
 * 独立存储键用于区分 Android 系统授权和书源自身配置。
 */
object ScriptPermissionConfig {
    private val settings by lazy { ScriptPermissionSettings(appCtx.defaultSharedPreferences) }
    val permissions get() = settings.permissions

    fun isAllowed(permission: ScriptPermission): Boolean = settings.isAllowed(permission)

    fun setAllowed(permission: ScriptPermission, allowed: Boolean) {
        settings.setAllowed(permission, allowed)
    }

    /** 必须在脚本引擎使用前调用；查询不缓存单次授权决定。 */
    fun initialize() {
        ScriptPermissionPolicy.isAllowed = ::isAllowed
    }
}

/** 存储与可观察状态共用同一份偏好，便于独立验证持久化和即时更新。 */
internal class ScriptPermissionSettings(private val preferences: SharedPreferences) {
    private fun key(permission: ScriptPermission) = "script_permission_${permission.name}"

    private val mutablePermissions = MutableStateFlow(snapshot())
    val permissions = mutablePermissions.asStateFlow()

    fun isAllowed(permission: ScriptPermission): Boolean =
        preferences.getBoolean(key(permission), true)

    /** apply 同步更新内存、后台落盘；返回前更新页面快照。 */
    @Synchronized
    fun setAllowed(permission: ScriptPermission, allowed: Boolean) {
        preferences.edit { putBoolean(key(permission), allowed) }
        mutablePermissions.value = snapshot()
    }

    private fun snapshot() = ScriptPermission.entries.associateWith { isAllowed(it) }
}
