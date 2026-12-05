package io.legado.app.ui.rss.read

import androidx.appcompat.app.AppCompatActivity
import io.legado.app.data.entities.BaseSource
import io.legado.app.help.webView.SourceJsExtensions
import io.legado.app.ui.web.ActivityScriptBridgeHost

/** RSS 与源脚本的旧入口，能力实现由中立桥和页面适配器共同提供。 */
@Suppress("unused")
open class RssJsExtensions(
    activity: AppCompatActivity?,
    source: BaseSource?,
    bookType: Int = 0
) : SourceJsExtensions(activity, source, bookType, ActivityScriptBridgeHost(activity, source, bookType))
