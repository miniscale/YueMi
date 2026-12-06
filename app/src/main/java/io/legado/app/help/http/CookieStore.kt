@file:Suppress("unused")

package io.legado.app.help.http

import androidx.annotation.Keep
import io.legado.app.data.appDb
import io.legado.app.data.entities.Cookie
import io.legado.app.help.http.api.CookieManagerInterface
import io.legado.app.utils.NetworkUtils
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 自动 Cookie 保留完整属性；显式手工 Cookie 仅对原主机和协议在本次进程内有效。 */
@Keep
object CookieStore : CookieManagerInterface {
    private val jars = mutableMapOf<String, ScopedCookieJar>()
    private val manual = ManualCookieJar()
    private var authenticationLoaded = false

    /** 全 scope 摘要保守使认证缓存失效，不把裸域名查询转成可发送的 Cookie。 */
    @Synchronized
    fun authenticationFingerprint(): String {
        if (!authenticationLoaded) {
            appDb.cookieDao.getOkHttpCookies().filter { it.url.startsWith("scope-v2|") }.forEach {
                if (it.url !in jars) jars[it.url] = ScopedCookieJar(it.cookie)
            }
            authenticationLoaded = true
        }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        // 首次读 Cookie 会创建空容器，但没有有效 Cookie 就不代表认证状态变化。
        (jars.toSortedMap().mapNotNull { (scope, jar) ->
            val state = jar.authenticationState()
            if (state.isEmpty()) null else "$scope|$state"
        } + manual.authenticationState()).forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun bucket(url: HttpUrl) = "scope-v2|" + NetworkUtils.getSubDomain(url.toString())
    private fun jar(url: HttpUrl): ScopedCookieJar = jars.getOrPut(bucket(url)) {
        ScopedCookieJar(appDb.cookieDao.get(bucket(url))?.cookie)
    }
    private fun persist(url: HttpUrl) {
        appDb.cookieDao.insert(Cookie(bucket(url), jar(url).encodePersistent()))
    }

    /** 手工 API 的输入是请求头，不推断响应属性，不继承旧扁平记录。 */
    @Synchronized
    override fun setCookie(url: String, cookie: String?) {
        manual.set(url, cookie.orEmpty())
    }

    @Synchronized
    override fun replaceCookie(url: String, cookie: String) {
        manual.replace(url, cookie)
    }

    /** 按完整 URL 筛选；同名不同 Path 的自动项不会转成 Map。读取没有删除副作用。 */
    @Synchronized
    override fun getCookie(url: String): String {
        val target = url.toHttpUrlOrNull() ?: return ""
        return CookieRequestPolicy.overlay(jar(target).header(target), listOf(manual.get(url)))
    }

    @Synchronized
    internal fun automatic(url: HttpUrl): List<okhttp3.Cookie> = jar(url).matching(url)

    /** 手工项以原主机的安全会话导出；先清除本次被覆盖的自动身份，避免更长 Path 抢优先。 */
    @Synchronized
    internal fun webViewCookies(url: HttpUrl): List<okhttp3.Cookie> {
        val explicit = cookieToMap(manual.get(url.toString()))
        return buildList {
            jar(url).matching(url).forEach { cookie ->
                if (cookie.name !in explicit) {
                    add(cookie)
                } else {
                    val deletion = okhttp3.Cookie.Builder().name(cookie.name).value("")
                        .path(cookie.path).expiresAt(Long.MIN_VALUE)
                    if (cookie.hostOnly) deletion.hostOnlyDomain(cookie.domain) else deletion.domain(cookie.domain)
                    if (cookie.secure) deletion.secure()
                    add(deletion.build())
                }
            }
            explicit.forEach { (name, value) ->
                val session = okhttp3.Cookie.Builder().name(name).value(value)
                    .hostOnlyDomain(url.host).path("/")
                if (url.isHttps) session.secure()
                add(session.build())
            }
        }
    }

    @Synchronized
    internal fun saveAutomatic(url: HttpUrl, cookies: List<okhttp3.Cookie>) {
        if (cookies.isEmpty()) return
        jar(url).save(cookies)
        persist(url)
    }

    @Synchronized
    internal fun remove(url: String, name: String? = null) {
        val target = url.toHttpUrlOrNull() ?: return
        jar(target).remove(target, name)
        manual.remove(url, name)
        persist(target)
    }

    override fun removeCookie(url: String) = remove(url)

    fun getKey(url: String, key: String): String = cookieToMap(getCookie(url))[key].orEmpty()

    /** 显式手工写入 WebView，同样限定原主机；不清除其他站点会话。 */
    fun setWebCookie(url: String, cookie: String) {
        val target = url.toHttpUrlOrNull() ?: return
        cookieToMap(cookie).forEach { (name, value) ->
            android.webkit.CookieManager.getInstance().setCookie(target.toString(),
                "$name=$value; Path=/" + if (target.isHttps) "; Secure" else "")
        }
    }

    override fun cookieToMap(cookie: String): MutableMap<String, String> = linkedMapOf<String, String>().apply {
        cookie.split(';').forEach { pair ->
            val split = pair.indexOf('=')
            if (split > 0) put(pair.substring(0, split).trim(), pair.substring(split + 1).trim())
        }
    }

    override fun mapToCookie(cookieMap: Map<String, String>?): String? =
        cookieMap?.takeIf { it.isNotEmpty() }?.entries?.joinToString("; ") { "${it.key}=${it.value}" }

    @Synchronized
    fun clear() {
        jars.keys.forEach { appDb.cookieDao.delete(it) }
        jars.clear()
        manual.clear()
        appDb.cookieDao.deleteOkHttp()
    }
}
