package io.legado.app.help

/**
 * 脚本共享缓存与原生私有缓存之间的键边界。
 * 登录及源变量继续经 source 的同源接口访问，不能通过共享 cache 绕过源身份。
 * 保留旧存储键以兼容备份恢复；所有脚本缓存接口在访问存储前执行同一检查。
 */
class ScriptCachePolicy(private val sourceKey: String?) {
    fun check(key: String): String {
        if (privatePrefixes.any { key.startsWith(it) } || key in privateKeys) {
            throw SecurityException("Script cache access denied for ${sourceKey ?: "unknown source"}")
        }
        return key
    }

    private companion object {
        val privatePrefixes = listOf(
            "loginHeader_", "userInfo_", "sourceVariable_", "v_", "infoMap_",
            "autoTaskCookie_", "autoTaskCookieKeys_", "coverGallery", "native-review-page-",
            "code_edit_", "sourceVerification_"
        )
        val privateKeys = setOf("autoTaskRules", "webReadConfig")
    }
}
