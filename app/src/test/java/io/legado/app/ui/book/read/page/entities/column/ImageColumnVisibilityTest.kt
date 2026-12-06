package io.legado.app.ui.book.read.page.entities.column

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import androidx.preference.PreferenceManager
import io.legado.app.data.entities.Book
import io.legado.app.help.DefaultData
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.ui.book.read.page.ContentTextView
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.utils.canvasrecorder.CanvasRecorder
import io.legado.app.utils.canvasrecorder.CanvasRecorderFactory
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx

class ImageColumnVisibilityTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context = mockk<Context>(relaxed = true)
    private val preferences = mockk<SharedPreferences>(relaxed = true)
    private var originalOptimizeRender = false
    private lateinit var bitmap: Bitmap
    private lateinit var column: ImageColumn
    private lateinit var view: ContentTextView

    @Before
    fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { context.filesDir } returns temporaryFolder.root
        mockkObject(AppConfig)
        every { AppConfig.bitmapCacheSize } returns 50
        originalOptimizeRender = AppConfig.optimizeRender
        AppConfig.optimizeRender = true
        isolateTextLineInitialization()
        mockkObject(CanvasRecorderFactory)
        every { CanvasRecorderFactory.create(any()) } returns mockk<CanvasRecorder>(relaxed = true)
        bitmap = mockk {
            every { width } returns 20
            every { height } returns 20
        }
        column = ImageColumn(
            start = 0f,
            end = 20f,
            src = "https://example.test/image.gif",
            isAnimated = true,
        ).apply {
            textLine = TextLine().apply {
                lineTop = 0f
                lineBottom = 20f
            }
        }
        view = mockk(relaxed = true)

        mockkObject(ImageProvider)
        every { ImageProvider.getImage(any(), any(), any(), any()) } returns bitmap
        every { view.imagePaint } returns mockk<Paint>(relaxed = true) {
            every { alpha } returns 255
            every { colorFilter } returns null
            every { xfermode } returns null
            every { maskFilter } returns null
            every { shader } returns null
        }
        ReadBook.book = Book(bookUrl = "image-column-test")
    }

    @After
    fun tearDown() {
        ReadBook.book = null
        unmockkObject(ImageProvider)
        AppConfig.optimizeRender = originalOptimizeRender
        unmockkObject(AppConfig)
        unmockkObject(CanvasRecorderFactory)
        unmockkConstructor(TextPaint::class)
        unmockkStatic(Typeface::class)
        unmockkObject(ReadBookConfig)
        unmockkObject(DefaultData)
        unmockkStatic(Resources::class)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test
    fun `offscreen animated image is not registered`() {
        val canvas = canvas(reject = true)

        column.draw(view, canvas)

        verify(exactly = 0) { view.registerAnimatedColumn(column) }
    }

    @Test
    fun `offscreen block image does not decode or render native bitmap`() {
        column.textLine.isImage = true
        column.draw(view, canvas(reject = true))
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
        verify(exactly = 0) { view.registerAnimatedColumn(column) }
    }

    @Test
    fun `offscreen native block is rejected before TextLine recording`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "native://review,{}", isAnimated = false, nativeCard = plan)
        val line = TextLine(lineTop = 0f, lineBottom = 20f, isImage = true)
        line.addColumn(native)
        line.draw(view, canvas(reject = true))
        verify(exactly = 0) { line.canvasRecorder.beginRecording(any(), any()) }
        verify(exactly = 0) { plan.drawTo(any(), any(), any()) }
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
    }

    @Test
    fun `image is registered while visible and not registered on a later clipped draw`() {
        var reject = false
        val canvas = canvas { reject }

        column.draw(view, canvas)
        reject = true
        column.draw(view, canvas)

        verify(exactly = 1) { view.registerAnimatedColumn(column) }
    }

    @Test
    fun `native plan draws directly without full card bitmap or image cache`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "native://review,{}", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        every { plan.drawTo(any(), any(), true) } returns true
        repeat(3) { native.draw(view, canvas(reject = false)) }
        verify(exactly = 3) { plan.drawTo(any(), any(), true) }
        verify(exactly = 0) { plan.render() }
        verify(exactly = 0) { ImageProvider.getNativeCardWithPlaceholder(any()) }
        verify(exactly = 0) { ImageProvider.getNativeCard(any()) }
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
    }

    @Test
    fun `disabled recording or animated sibling retains warm bitmap path`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "native://review,{}", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        every { ImageProvider.getNativeCardWithPlaceholder(plan) } returns bitmap
        AppConfig.optimizeRender = false
        native.draw(view, canvas(reject = false))
        AppConfig.optimizeRender = true
        native.textLine.hasAnimatedColumn = true
        native.draw(view, canvas(reject = false))
        verify(exactly = 0) { plan.drawTo(any(), any(), any()) }
        verify(exactly = 2) { ImageProvider.getNativeCardWithPlaceholder(plan) }
    }

    @Test
    fun `special image paint retains bitmap compatibility path`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "native://review,{}", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        every { view.imagePaint.alpha } returns 128
        every { ImageProvider.getNativeCardWithPlaceholder(plan) } returns bitmap
        native.draw(view, canvas(reject = false))
        verify(exactly = 0) { plan.drawTo(any(), any(), any()) }
        verify(exactly = 1) { ImageProvider.getNativeCardWithPlaceholder(plan) }
    }

    @Test
    fun `expired legacy avatar retains measured native geometry during direct drawing`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "data:image/svg+xml;base64,PHN2Zy8+", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        every { plan.drawTo(any(), any(), any()) } answers { thirdArg<Boolean>() }
        repeat(3) { native.draw(view, canvas(reject = false)) }
        verify(exactly = 3) { plan.drawTo(any(), any(), true) }
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
    }

    @Test
    fun `legacy card bitmap path uses measured avatar placeholder instead of original SVG`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "data:image/svg+xml;base64,PHN2Zy8+", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        AppConfig.optimizeRender = false
        every { ImageProvider.getNativeCard(plan) } returns null
        every { ImageProvider.getNativeCardWithPlaceholder(plan) } returns bitmap
        native.draw(view, canvas(reject = false))
        verify(exactly = 1) { ImageProvider.getNativeCardWithPlaceholder(plan) }
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
    }

    @Test
    fun `failed legacy direct draw still uses native bitmap fallback`() {
        val plan = mockk<io.legado.app.model.NativeReviewCardRenderer.Prepared>()
        val native = column.copy(src = "data:image/svg+xml;base64,PHN2Zy8+", isAnimated = false, nativeCard = plan)
        native.textLine = column.textLine.apply { isImage = true }
        every { plan.drawTo(any(), any(), true) } returns false
        every { ImageProvider.getNativeCardWithPlaceholder(plan) } returns bitmap
        native.draw(view, canvas(reject = false))
        verify(exactly = 1) { ImageProvider.getNativeCardWithPlaceholder(plan) }
        verify(exactly = 0) { ImageProvider.getImage(any(), any(), any(), any()) }
    }

    /** 保留真实图片列绘制入口，只隔离空行占位对象附带的 Android 配置与画笔初始化。 */
    private fun isolateTextLineInitialization() {
        // 直接隔离显示资源，让单位换算走已有的无显示指标回退，避免静态扩展未拦截时访问 Android 桩。
        mockkStatic(Resources::class)
        every { Resources.getSystem() } returns mockk<Resources> {
            every { displayMetrics } returns null
        }
        mockkObject(DefaultData)
        every { DefaultData.readConfigs } returns List(6) { ReadBookConfig.Config() }
        mockkObject(ReadBookConfig)
        every { ReadBookConfig.textColor } returns 0
        every { ReadBookConfig.paragraphIndent } returns ""

        val typeface = mockk<Typeface>(relaxed = true)
        mockkStatic(Typeface::class)
        every { Typeface.create(null as Typeface?, Typeface.NORMAL) } returns typeface
        mockkConstructor(TextPaint::class)
        every { anyConstructed<TextPaint>().set(any<Paint>()) } just Runs
        every { anyConstructed<TextPaint>().set(any<TextPaint>()) } just Runs
        every { anyConstructed<TextPaint>().setColor(any()) } just Runs
        every { anyConstructed<TextPaint>().setLetterSpacing(any()) } just Runs
        every { anyConstructed<TextPaint>().setTypeface(any()) } returns typeface
        every { anyConstructed<TextPaint>().setTextSize(any()) } just Runs
        every { anyConstructed<TextPaint>().setAntiAlias(any()) } just Runs
        every { anyConstructed<TextPaint>().setLinearText(any()) } just Runs
        every { anyConstructed<TextPaint>().getTextSize() } returns 20f
        every { anyConstructed<TextPaint>().getFontMetrics() } returns Paint.FontMetrics()
    }

    private fun canvas(reject: Boolean): Canvas = canvas { reject }

    @Suppress("DEPRECATION")
    private fun canvas(shouldReject: () -> Boolean): Canvas = mockk(relaxed = true) {
        every { quickReject(any<RectF>(), any<Canvas.EdgeType>()) } answers { shouldReject() }
        every { quickReject(any<Float>(), any<Float>(), any<Float>(), any<Float>(), any<Canvas.EdgeType>()) } answers { shouldReject() }
    }
}
