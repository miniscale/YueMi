package io.legado.app.help.http

import okhttp3.Cookie
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Connection

/** 自动响应保留属性，发送时按目标 URL 重新筛选；显式请求头只保留在原始 origin。 */
@Suppress("ConstPropertyName")
object CookieManager {
    const val cookieJarHeader = "CookieJar"

    fun saveResponse(response: Response) = saveCookiesFromHeaders(response.request.url, response.headers)

    fun saveResponse(response: Connection.Response) {
        val url = response.url().toHttpUrlOrNull() ?: return
        val headers = Headers.Builder().apply {
            response.multiHeaders().forEach { (key, values) -> values.forEach { add(key, it) } }
        }.build()
        saveCookiesFromHeaders(url, headers)
    }

    private fun saveCookiesFromHeaders(url: HttpUrl, headers: Headers) {
        CookieStore.saveAutomatic(url, Cookie.parseAll(url, headers))
    }

    /** 重定向携带 tag 而非已拼接的凭据，避免前一跳的 Cookie 被当成显式输入。 */
    fun loadRequest(request: Request): Request = CookieRequestPolicy.load(request) {
        CookieStore.getCookie(it.toString())
    }

    fun isEnabled(request: Request): Boolean = CookieRequestPolicy.isEnabled(request)

    /** 兼容旧调用名；必须传完整 URL，裸域名无法证明协议和路径时返回空。 */
    fun getSessionCookie(url: String): String? = url.toHttpUrlOrNull()?.let { target ->
        CookieStore.automatic(target).filter { !it.persistent }.getString()
    }

    fun getCookieNoSession(url: String): String = url.toHttpUrlOrNull()?.let { target ->
        CookieStore.automatic(target).filter { it.persistent }.getString()
    }.orEmpty()

    /** 仅供显式手工请求头兼容工具；自动 Cookie 不经过 Map。 */
    fun mergeCookies(vararg cookies: String?): String? = CookieStore.mapToCookie(mergeCookiesToMap(*cookies))

    fun mergeCookiesToMap(vararg cookies: String?): MutableMap<String, String> =
        linkedMapOf<String, String>().apply { cookies.filterNotNull().forEach { putAll(CookieStore.cookieToMap(it)) } }

    fun removeCookie(url: String, key: String) = CookieStore.remove(url, key)

    /** 自动项保留完整属性，手工项以原主机安全会话导出；不导入无属性回流。 */
    fun applyToWebView(url: String) {
        val target = url.toHttpUrlOrNull() ?: return
        val manager = android.webkit.CookieManager.getInstance()
        CookieStore.webViewCookies(target).forEach { manager.setCookie(target.toString(), it.toString()) }
    }

    fun List<Cookie>.getString(): String = joinToString("; ") { "${it.name}=${it.value}" }
}
