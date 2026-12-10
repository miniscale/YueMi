package io.legado.app.ui.rss.article

import android.content.Context
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.RequestBuilder
import io.legado.app.R
import io.legado.app.data.entities.RssArticle
import io.legado.app.help.glide.ImageLoader
import io.legado.app.utils.getCompatColor
import io.mockk.*
import org.junit.After
import org.junit.Before
import org.junit.Test

class RssArticleBinderTest {
    private val context = mockk<Context>()
    private val title = mockk<TextView>(relaxed = true)
    private val date = mockk<TextView>(relaxed = true)
    private val image = mockk<ImageView>(relaxed = true)
    private val request = mockk<RequestBuilder<Drawable>>(relaxed = true)
    private val binder = RssArticleBinder(context)

    @Before fun setup() {
        mockkStatic("io.legado.app.utils.ContextExtensionsKt")
        // Glide 的 Option 初始化依赖 TextUtils；JVM 只替身这一平台字符串判断。
        mockkStatic(android.text.TextUtils::class)
        every { android.text.TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkObject(ImageLoader)
        // 扩展函数静态调用的首参是 Context，颜色资源位于第二个参数。
        every { context.getCompatColor(any()) } answers { secondArg<Int>() }
        every { ImageLoader.load(context, matchNullable<String> { true }) } returns request
        every { request.apply(any<com.bumptech.glide.request.RequestOptions>()) } returns request
        every { request.placeholder(any<Int>()) } returns request
        every { request.addListener(any()) } returns request
    }

    @After fun cleanup() {
        unmockkObject(ImageLoader)
        unmockkStatic(android.text.TextUtils::class)
        unmockkStatic("io.legado.app.utils.ContextExtensionsKt")
    }

    @Test fun `payload changes only requested title fields`() {
        binder.bind(RssArticle(title = "新标题", read = true), listOf("read", "title"),
            title, date, image, false, R.drawable.image_rss_article)
        verify { title.text = "新标题"; title.setTextColor(R.color.tv_text_summary) }
        verify(exactly = 0) { date.setText(any<CharSequence>()) }
        verify(exactly = 0) { ImageLoader.load(context, matchNullable<String> { true }) }
    }

    @Test fun `unknown payload keeps full binding untouched`() {
        binder.bind(RssArticle(), listOf("unknown"), title, date, image, false,
            R.drawable.image_rss_article)
        verify { title wasNot Called; date wasNot Called; image wasNot Called }
    }

    @Test fun `blank image in list is hidden without a request`() {
        binder.bind(RssArticle(image = "  "), emptyList(), title, date, image, false,
            R.drawable.image_rss_article)
        verify { image.visibility = android.view.View.GONE }
        verify(exactly = 0) { ImageLoader.load(context, matchNullable<String> { true }) }
    }

    @Test fun `list image failure hides and success restores the same view`() {
        val listener = slot<com.bumptech.glide.request.RequestListener<Drawable>>()
        every { request.addListener(capture(listener)) } returns request
        binder.bind(RssArticle(image = "https://example.org/image", pubDate = "日期"),
            emptyList(), title, date, image, false, R.drawable.image_rss_article)
        verify { date.text = "日期"; request.into(image) }
        org.junit.Assert.assertFalse(listener.captured.onLoadFailed(null, null, mockk(), false))
        verify { image.visibility = android.view.View.GONE }
        // 让 JVM mock 反映失败回调后的真实隐藏状态，visible() 才会执行恢复写入。
        every { image.visibility } returns android.view.View.GONE
        org.junit.Assert.assertFalse(listener.captured.onResourceReady(mockk(), "image", null,
            com.bumptech.glide.load.DataSource.REMOTE, false))
        verify { image.visibility = android.view.View.VISIBLE }
    }

    @Test fun `grid preserves the supplied style placeholder even without image`() {
        for (placeholder in listOf(R.drawable.image_rss_article, R.drawable.transparent_placeholder)) {
            binder.bind(RssArticle(), emptyList(), title, date, image, true, placeholder)
            verify { request.placeholder(placeholder); request.into(image) }
        }
    }
}
