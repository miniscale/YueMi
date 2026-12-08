package io.legado.app.help.http

import okhttp3.HttpUrl
import okhttp3.Request

/** 双栈手动跳转共用的 origin 边界；CookieJar 标记和 tag 保留，自动 Cookie 由目标请求重新筛选。 */
internal object RedirectRequestPolicy {
    fun builder(request: Request, target: HttpUrl): Request.Builder =
        request.newBuilder().url(target).apply {
            val origin = request.url
            if (origin.scheme != target.scheme || origin.host != target.host || origin.port != target.port) {
                // 这些头绑定上一站的身份或 authority，不能随手动复制的请求进入另一 origin。
                removeHeader("Authorization")
                removeHeader("Proxy-Authorization")
                removeHeader("Cookie")
                removeHeader("Cookie2")
                removeHeader("Host")
            }
        }
}
