package com.script.rhino

/** Script-visible host capabilities controlled by the application. */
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

/** Dynamic policy hook so already-created Rhino scopes observe preference changes. */
object ScriptPermissionPolicy {
    @Volatile
    var isAllowed: (ScriptPermission) -> Boolean = { true }

    fun check(permission: ScriptPermission): Boolean = isAllowed(permission)
}
