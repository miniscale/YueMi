package io.legado.app.lib.cronet

/** 跨引擎无法判断服务端是否已执行请求，只重放无请求体的安全读取。 */
internal object CronetFallbackPolicy {
    fun canReplay(method: String, hasBody: Boolean, canceled: Boolean): Boolean =
        !canceled && !hasBody && method in setOf("GET", "HEAD", "OPTIONS")
}
