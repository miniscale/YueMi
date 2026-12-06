package io.legado.app.help.webView

/**
 * 异步桥以来源与主框架鉴权；此策略额外收窄模板的子文档及表单能力。
 * 策略必须在模板任何字节之前进入解析器，不能替代原生侧框架鉴权。
 */
internal object LocalHtmlBridgePolicy {
    fun protect(html: String): String =
        "<!doctype html><html><head><meta http-equiv=\"Content-Security-Policy\" " +
            "content=\"frame-src 'none'; child-src 'none'; object-src 'none'; form-action 'none'\">" +
            "</head>" + html
}
