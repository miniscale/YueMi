package io.legado.app.help.webView

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * 远端简介的展示边界：实例不进入受信模板共享池，且从不安装原生接口。
 * 保留网页自身 JS 以支持排版，但不执行书源 jsLib，也不将链接交给有桥的原生宿主。
 */
object UntrustedHtmlWebView {
    /** 必须在主线程创建；调用方负责移除父视图并销毁实例。 */
    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, onPageFinished: (WebView) -> Unit): WebView =
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?, request: WebResourceRequest?
                ): Boolean = request == null || !request.hasGesture()
                    || request.url.scheme !in setOf("http", "https")

                // API 23 使用旧回调，保守阻断导航以保持同样的原生能力边界。
                @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean = true

                override fun onPageFinished(view: WebView, url: String?) {
                    onPageFinished(view)
                }
            }
        }
}
