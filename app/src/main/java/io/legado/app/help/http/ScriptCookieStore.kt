package io.legado.app.help.http

import androidx.annotation.Keep
import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.help.http.api.CookieManagerInterface
import io.legado.app.utils.NetworkUtils

/**
 * 仅供脚本绑定的 Cookie 门面；原生网络栈继续使用 CookieStore。
 *
 * 原 getter 会裁剪并删除超长 Cookie。关闭删除权限时改为纯读取，不能借读取清理存储。
 * 每次调用检查权限，已缓存的方法引用也不能保留旧授权。
 */
@Keep
object ScriptCookieStore : CookieManagerInterface {
    override fun getCookie(url: String): String {
        requirePermission(ScriptPermission.COOKIE_READ)
        if (ScriptPermissionPolicy.check(ScriptPermission.COOKIE_DELETE)) {
            return CookieStore.getCookie(url)
        }
        val domain = NetworkUtils.getSubDomain(url)
        val cookies = CookieManager.mergeCookiesToMap(
            CookieManager.getCookieNoSession(url), CookieManager.getSessionCookie(domain)
        )
        return CookieStore.mapToCookie(cookies).orEmpty()
    }

    fun getKey(url: String, key: String): String = cookieToMap(getCookie(url))[key].orEmpty()

    override fun setCookie(url: String, cookie: String?) {
        requirePermission(ScriptPermission.COOKIE_WRITE)
        if (cookie.isNullOrBlank()) requirePermission(ScriptPermission.COOKIE_DELETE)
        CookieStore.setCookie(url, cookie)
    }

    override fun replaceCookie(url: String, cookie: String) {
        requirePermission(ScriptPermission.COOKIE_WRITE)
        CookieStore.replaceCookie(url, cookie)
    }

    /** 原实现会先删除全部会话 Cookie，必须同时获得删除授权。 */
    fun setWebCookie(url: String, cookie: String) {
        requirePermission(ScriptPermission.COOKIE_WRITE)
        requirePermission(ScriptPermission.COOKIE_DELETE)
        CookieStore.setWebCookie(url, cookie)
    }

    override fun removeCookie(url: String) {
        requirePermission(ScriptPermission.COOKIE_DELETE)
        CookieStore.removeCookie(url)
    }

    fun clear() {
        requirePermission(ScriptPermission.COOKIE_DELETE)
        CookieStore.clear()
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> =
        CookieStore.cookieToMap(cookie)

    override fun mapToCookie(cookieMap: Map<String, String>?): String? =
        CookieStore.mapToCookie(cookieMap)

    private fun requirePermission(permission: ScriptPermission) {
        if (!ScriptPermissionPolicy.check(permission)) {
            throw SecurityException("Script permission denied: ${permission.name}")
        }
    }
}
