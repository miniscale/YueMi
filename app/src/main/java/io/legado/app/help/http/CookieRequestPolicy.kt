package io.legado.app.help.http

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** 保存显式请求头的来源，重定向时重新选择自动 Cookie，不能复用上一跳的拼接头。 */
internal object CookieRequestPolicy {
    private data class Input(val origin: HttpUrl, val explicit: List<String>)

    fun isEnabled(request: Request): Boolean =
        request.header("CookieJar") != null || request.tag(Input::class.java) != null

    fun load(request: Request, automatic: (HttpUrl) -> String): Request {
        val input = request.tag(Input::class.java) ?: Input(request.url, request.headers.values("Cookie"))
        val sameOrigin = request.url.scheme == input.origin.scheme && request.url.host == input.origin.host
            && request.url.port == input.origin.port
        val header = overlay(automatic(request.url), if (sameOrigin) input.explicit else emptyList())
        return request.newBuilder().tag(Input::class.java, input).removeHeader("Cookie").apply {
            if (header.isNotEmpty()) header("Cookie", header)
        }.build()
    }

    /** 显式值覆盖对应名称，但没有被覆盖的自动项保持顺序与重复名称。 */
    fun overlay(automatic: String, explicit: List<String>): String {
        val pairs = explicit.flatMap { it.split(';') }.map { it.trim() }.filter { it.contains('=') }
        val names = pairs.map { it.substringBefore('=').trim() }.toSet()
        return (automatic.split(';').map { it.trim() }
            .filter { it.isNotEmpty() && it.substringBefore('=').trim() !in names } + pairs).joinToString("; ")
    }
}

/** 新的显式手工请求头策略：原协议、原主机、全部路径、仅内存。裸域名输入保守拒绝。 */
internal class ManualCookieJar {
    private val values = mutableMapOf<String, String>()
    private fun key(url: String): String? = url.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}" }
    private fun pairs(value: String): Map<String, String> = value.split(';').mapNotNull {
        val index = it.indexOf('=')
        if (index <= 0) null else it.substring(0, index).trim() to it.substring(index + 1).trim()
    }.toMap()

    fun get(url: String): String = key(url)?.let { values[it] }.orEmpty()
    fun set(url: String, value: String) {
        val key = key(url) ?: return
        values[key] = pairs(value).entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
    fun replace(url: String, value: String) = set(url, CookieRequestPolicy.overlay(get(url), listOf(value)))
    fun remove(url: String, name: String? = null) {
        val key = key(url) ?: return
        if (name == null) values.remove(key) else {
            values[key] = pairs(get(url)).filterKeys { it != name }.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }
    }
    fun authenticationState(): String = values.toSortedMap().entries.joinToString("\n") { "${it.key}|${it.value}" }
    fun clear() = values.clear()
}
