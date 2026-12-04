package com.script.rhino

/** 由应用策略控制的脚本宿主能力分类；实际检查由各调用边界执行，不代表 Android 系统授权。 */
enum class ScriptPermission {
    COOKIE_READ,
    COOKIE_WRITE,
    COOKIE_DELETE,
    BOOK_READ,
    BOOK_MODIFY,
    BOOK_DELETE,
    JAVA_LANG,
    JAVA_IO,
    JAVA_NET,
    ANDROID_CONTENT,
    ANDROID_NET,
    ANDROID_OS,
    TOAST,
    LONG_TOAST,
}

/** 每次检查均查询当前策略，使已创建的 Rhino 作用域也能感知偏好变更；未安装策略时默认允许。 */
object ScriptPermissionPolicy {
    @Volatile
    var isAllowed: (ScriptPermission) -> Boolean = { true }

    fun check(permission: ScriptPermission): Boolean = isAllowed(permission)
}
