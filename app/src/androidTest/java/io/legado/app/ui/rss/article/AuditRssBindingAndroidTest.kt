package io.legado.app.ui.rss.article

import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.R
import io.legado.app.data.entities.RssArticle
import org.junit.Assert.*
import org.junit.Test

/** 使用真实Android控件检查公共绑定和局部更新；图片网络加载、点击及列表复用另测。 */
class AuditRssBindingAndroidTest {
    @Test
    fun payloadDoesNotRebindDateOrImageAndBlankListImageHides() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, R.style.AppTheme_Light)
            val binder = RssArticleBinder(context)
            val title = TextView(context)
            val date = TextView(context).apply { text = "keep-date" }
            val image = ImageView(context).apply { visibility = View.VISIBLE }
            binder.bind(RssArticle(title = "title", read = true), listOf("read", "title"), title, date, image, false, R.drawable.image_rss_article)
            assertEquals("title", title.text.toString())
            assertEquals("keep-date", date.text.toString())
            assertEquals(View.VISIBLE, image.visibility)
            binder.bind(RssArticle(title = "second", pubDate = "new-date", image = "  "), emptyList(), title, date, image, false, R.drawable.image_rss_article)
            assertEquals("second", title.text.toString())
            assertEquals("new-date", date.text.toString())
            assertEquals(View.GONE, image.visibility)
            binder.bind(RssArticle(title = "ignored"), listOf("unknown"), title, date, image, false, R.drawable.transparent_placeholder)
            assertEquals("second", title.text.toString())
        }
    }
}
