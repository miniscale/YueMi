package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextPaint
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewCardRendererTest {
    private fun src(json: String) =
        "data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"

    private fun paint(size: Float = 20f) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        typeface = Typeface.DEFAULT
    }

    private fun prepare(
        json: String,
        width: Int = 400,
        maxHeight: Int = 2_000,
        template: NativeReviewCardTemplate.Config = NativeReviewCardTemplate.Config()
    ) = NativeReviewCardRenderer.prepare(src(json), width, maxHeight, paint(), Color.BLACK, Color.WHITE, template)

    @Test
    fun bindingAvatarsReusesGeometryAndMatchesFreshPreparation() {
        val raw = src("""{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"avatar","text":"完整正文","groups":[],"replyCount":0,"footer":"页尾"}""")
        val geometry = NativeReviewCardRenderer.prepare(raw, 400, 2000, paint(), Color.BLACK, Color.WHITE)!!
        val avatar = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        try {
            val bound = geometry.withAvatars(mapOf("avatar" to avatar))
            val fresh = NativeReviewCardRenderer.prepare(raw, 400, 2000, paint(), Color.BLACK, Color.WHITE,
                avatarBitmaps = mapOf("avatar" to avatar))!!
            assertEquals(geometry.size, bound.size)
            assertEquals(fresh.cacheKey, bound.cacheKey)
            assertNotEquals(geometry.cacheKey, bound.cacheKey)
            val first = bound.render()!!
            val second = fresh.render()!!
            try { assertTrue(first.sameAs(second)) } finally { first.recycle(); second.recycle() }
            avatar.eraseColor(Color.BLUE)
            assertNull(bound.render())
            assertNotNull(bound.placeholderFallback!!.render()?.also { it.recycle() })
            assertNotNull(geometry.render()?.also { it.recycle() })
        } finally { avatar.recycle() }
    }

    @Test
    fun everyTypographyColorKeyReachesCanvasIncludingInlineRuns() {
        val cards = mapOf(
            "godReview" to """{"v":1,"kind":"godReview","text":"正文","paragraphId":"1"}""",
            "authorReview" to """{"v":1,"kind":"authorReview","text":"正文","paragraphId":"1"}""",
            "authorSay" to """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[{"name":"书友群","tips":"群说明","number":"00123","actionUrl":""}],"replyCount":3,"footer":"页尾"}""",
            "chapterSay" to """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":2}]}""",
        )
        NativeReviewCardTypography.Item.values().forEach { item ->
            val template = NativeReviewCardTemplate.Config(textColors = mapOf(item.jsonKey to NativeReviewCardTemplate.ThemeColor(day = "#FF00FF")))
            val bitmap = prepare(cards.getValue(item.kind), template = template)!!.render()!!
            try {
                var found = false
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                    if (bitmap.getPixel(x, y) == Color.MAGENTA) found = true
                }
                assertTrue("Missing Canvas color for ${item.jsonKey}", found)
            } finally { bitmap.recycle() }
        }
    }

    @Test
    fun avatarGeometryUsesDpRetainsDefaultsAndDoesNotChangeOtherCardKinds() {
        val cards = mapOf(
            "authorSay" to """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":3,"footer":"页尾"}""",
            "chapterSay" to """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":2}]}"""
        )
        for ((kind, json) in cards) for (density in listOf(1f, 2f)) {
            fun template(style: String, target: String = kind) = NativeReviewCardTemplate.parse("""{"v":1,"avatars":{"$target":$style}}""")!!
            fun plan(config: NativeReviewCardTemplate.Config) = NativeReviewCardRenderer.prepare(
                src(json), 400, 2000, paint(), Color.BLACK, Color.WHITE, config, density = density)!!
            fun assertSame(a: NativeReviewCardTemplate.Config, b: NativeReviewCardTemplate.Config) {
                val first = plan(a).render()!!; val second = plan(b).render()!!
                try { assertTrue(first.sameAs(second)) } finally { first.recycle(); second.recycle() }
            }
            val defaults = NativeReviewCardTemplate.Config()
            assertSame(defaults, template("""{"sizeDp":${40f / density},"gapDp":${11f / density},"cornerRadiusDp":${20f / density}}"""))
            assertSame(defaults, template("{}"))
            assertSame(defaults, template("""{"sizeDp":8,"gapDp":96,"cornerRadiusDp":0}""", if (kind == "authorSay") "chapterSay" else "authorSay"))
            val circular = template("""{"sizeDp":16,"gapDp":8,"cornerRadiusDp":8}""")
            assertSame(circular, template("""{"sizeDp":16,"gapDp":8,"cornerRadiusDp":48}"""))
            val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
            try {
                fun imagePlan(radius: Int) = NativeReviewCardRenderer.prepare(src(json), 400, 2000,
                    paint(), Color.BLACK, Color.WHITE, template("""{"sizeDp":16,"gapDp":8,"cornerRadiusDp":$radius}"""),
                    avatarBitmaps = mapOf("" to image), density = density)!!
                val square = imagePlan(0).render()!!; val round = imagePlan(48).render()!!
                try {
                    var squarePixels = 0; var roundPixels = 0
                    for (y in 0 until square.height) for (x in 0 until square.width) {
                        if (square.getPixel(x, y) == Color.MAGENTA) squarePixels++
                        if (round.getPixel(x, y) == Color.MAGENTA) roundPixels++
                    }
                    assertEquals((16 * density).toInt() * (16 * density).toInt(), squarePixels)
                    assertTrue(roundPixels in 1 until squarePixels)
                    assertNotEquals(imagePlan(0).cacheKey, imagePlan(48).cacheKey)
                } finally { square.recycle(); round.recycle() }
            } finally { image.recycle() }
        }
    }

    @Test
    fun tinyPlaceholderIsClippedAndAvatarGapDoesNotChangeBodySpacing() {
        fun json(name: String, footer: String = "页尾") = """{"v":1,"kind":"authorSay","authorName":"$name","avatarUrl":"","text":"正文","groups":[],"replyCount":3,"footer":"$footer"}"""
        fun config(size: Int, gap: Int) = NativeReviewCardTemplate.parse("""{"v":1,"authorSayTitle":"固定标题","avatars":{"authorSay":{"sizeDp":$size,"gapDp":$gap,"cornerRadiusDp":0}}}""")!!
        val first = prepare(json("田", footer = ""), template = config(8, 0))!!.render()!!
        val second = prepare(json("一", footer = ""), template = config(8, 0))!!.render()!!
        try {
            var minY = first.height; var maxY = -1
            for (y in 0 until first.height) for (x in 0 until first.width) {
                if (first.getPixel(x, y) != second.getPixel(x, y)) {
                    assertTrue("首字不能溢出8px头像宽度", x in 15 until 23)
                    minY = minOf(minY, y); maxY = maxOf(maxY, y)
                }
            }
            assertTrue(maxY >= minY)
            assertTrue("首字不能溢出8px头像高度", maxY - minY < 8)
        } finally { first.recycle(); second.recycle() }
        val near = prepare(json("甲"), template = config(40, 0))!!.render()!!
        val far = prepare(json("甲"), template = config(40, 24))!!.render()!!
        try {
            assertEquals(near.height, far.height)
            for (y in 60 until near.height) for (x in 0 until near.width) {
                assertEquals("头像名字间距不能改变正文段距", near.getPixel(x, y), far.getPixel(x, y))
            }
        } finally { near.recycle(); far.recycle() }
    }

    @Test
    fun groupedAppearanceMatchesGlobalGeometryForBothCardFamilies() {
        val cards = mapOf(
            "godReview" to """{"v":1,"kind":"godReview","text":"正文","paragraphId":"1"}""",
            "authorReview" to """{"v":1,"kind":"authorReview","text":"正文","paragraphId":"1"}""",
            "authorSay" to """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":3,"footer":"页尾"}""",
            "chapterSay" to """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":2}]}"""
        )
        for ((kind, json) in cards) {
            val group = if (kind == "godReview" || kind == "authorReview") "review" else "discussion"
            val otherGroup = if (group == "review") "discussion" else "review"
            val grouped = NativeReviewCardTemplate.parse("""{"v":1,"appearance":{"$group":{"paddingEm":1.5,"gapEm":1,"cornerRadiusEm":0}}}""")!!
            val unrelated = NativeReviewCardTemplate.parse("""{"v":1,"appearance":{"$otherGroup":{"paddingEm":1.5,"gapEm":1,"cornerRadiusEm":0}}}""")!!
            val global = NativeReviewCardTemplate.Config(paddingEm = 1.5f, gapEm = 1f, cornerRadiusEm = 0f)
            for (typography in listOf(null, NativeReviewCardTypography.Config())) {
                fun plan(template: NativeReviewCardTemplate.Config) = NativeReviewCardRenderer.prepare(
                    src(json), 400, 2000, paint(), Color.BLACK, Color.WHITE, template,
                    typography = typography)!!
                val basePlan = plan(NativeReviewCardTemplate.Config())
                val groupedPlan = plan(grouped)
                val baseline = basePlan.render()!!
                val actual = groupedPlan.render()!!
                val expected = plan(global).render()!!
                val unaffected = plan(unrelated).render()!!
                try {
                    assertTrue("分组几何应与对应全局尺寸一致：$kind", expected.sameAs(actual))
                    assertFalse("分组外观必须实际改变画布：$kind", baseline.sameAs(actual))
                    assertTrue("另一组外观不得影响当前卡片：$kind", baseline.sameAs(unaffected))
                    assertNotEquals(basePlan.cacheKey, groupedPlan.cacheKey)
                } finally {
                    baseline.recycle(); actual.recycle(); expected.recycle(); unaffected.recycle()
                }
            }
        }
    }

    @Test
    fun thicknessOnlyPreservesUnspecifiedLegacyDividerSpacing() {
        val json = """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[{"userName":"甲","text":"正文","createTime":"今天","agreeAmount":2},{"userName":"乙","text":"正文","createTime":"今天","agreeAmount":3}]}"""
        for (density in listOf(1f, 2f)) {
            for (typography in listOf(null, NativeReviewCardTypography.Config())) {
                fun plan(thickness: Float?) = NativeReviewCardRenderer.prepare(
                    src(json), 400, 2000, paint(), Color.BLACK, Color.WHITE,
                    NativeReviewCardTemplate.Config(divider = NativeReviewCardTemplate.Divider(thicknessDp = thickness)),
                    typography = typography, density = density)!!
                val legacy = plan(null).render()!!
                val sameThickness = plan(1f / density).render()!!
                try {
                    assertEquals(legacy.height, sameThickness.height)
                    assertTrue("Explicit one-pixel thickness must retain legacy spacing", legacy.sameAs(sameThickness))
                    assertEquals(3, plan(4f / density).size.height - plan(null).size.height)
                } finally { legacy.recycle(); sameThickness.recycle() }
            }
        }
    }

    @Test
    fun optionalThemeStylesChangeCanvasPixelsAndDividerGeometry() {
        val json = """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[{"userName":"甲","text":"正文","createTime":"今天","agreeAmount":2},{"userName":"乙","text":"正文","createTime":"今天","agreeAmount":3}]}"""
        val template = NativeReviewCardTemplate.Config(
            showChapterAvatar = false,
            cardBackground = mapOf("chapterSay" to NativeReviewCardTemplate.ThemeColor("#112233", "#223344")),
            textColors = NativeReviewCardTypography.Item.values().associate { it.jsonKey to NativeReviewCardTemplate.ThemeColor("#FF0000", "#00FF00") },
            divider = NativeReviewCardTemplate.Divider(0.5f, 4f, 6f, NativeReviewCardTemplate.ThemeColor("#0000FF", "#FFFF00")),
        )
        fun plan(night: Boolean, style: NativeReviewCardTemplate.Config = template) = NativeReviewCardRenderer.prepare(
            src(json), 400, 2000, paint(), Color.BLACK, Color.WHITE, style,
            isNightTheme = night, typography = NativeReviewCardTypography.Config(), density = 2f)!!
        val day = plan(false).render()!!
        val night = plan(true).render()!!
        try {
            assertEquals(Color.parseColor("#112233"), day.getPixel(200, day.height - 5))
            assertEquals(Color.parseColor("#223344"), night.getPixel(200, night.height - 5))
            fun count(bitmap: Bitmap, color: Int): Int {
                var count = 0
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) if (bitmap.getPixel(x, y) == color) count++
                return count
            }
            assertTrue(count(day, Color.RED) > 0)
            assertTrue(count(night, Color.GREEN) > 0)
            assertTrue(count(day, Color.BLUE) > 500)
            assertTrue(count(night, Color.YELLOW) > 500)
            assertEquals(24, plan(false).size.height - plan(false, template.copy(divider = template.divider.copy(verticalSpacingDp = 0f))).size.height)
            assertNotEquals(plan(false).cacheKey, plan(true).cacheKey)
        } finally { day.recycle(); night.recycle() }
    }

    @Test
    fun directDrawingMatchesExportPixelsAndRestoresCanvasAtTranslatedOrigin() {
        val cards = listOf(
            """{"v":1,"kind":"godReview","text":"神评😀","paragraphId":"1"}""",
            """{"v":1,"kind":"authorReview","text":"评论正文","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"完整正文","groups":[],"replyCount":3,"footer":"页尾"}""",
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":2}]}"""
        )
        cards.forEach { json ->
            val plan = prepare(json)!!
            val exported = plan.render()!!
            val direct = Bitmap.createBitmap(420, plan.size.height + 30, Bitmap.Config.ARGB_8888)
            val expected = Bitmap.createBitmap(direct.width, direct.height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = android.graphics.Canvas(direct)
                val saveCount = canvas.saveCount
                val destination = android.graphics.RectF(10f, 15f, 410f, 15f + plan.size.height)
                assertTrue(plan.drawTo(canvas, destination, false))
                assertEquals(saveCount, canvas.saveCount)
                android.graphics.Canvas(expected).drawBitmap(exported, 10f, 15f, null)
                assertMatchingPixelsAtClipBoundary(expected, direct, destination)
                val atOrigin = Bitmap.createBitmap(exported.width, exported.height, Bitmap.Config.ARGB_8888)
                try {
                    assertTrue(plan.drawTo(android.graphics.Canvas(atOrigin),
                        android.graphics.RectF(0f, 0f, exported.width.toFloat(), exported.height.toFloat()), false))
                    assertTrue("Untranslated drawing must exactly match export for $json", atOrigin.sameAs(exported))
                } finally {
                    atOrigin.recycle()
                }
            } finally {
                exported.recycle(); direct.recycle(); expected.recycle()
            }
        }
    }

    /**
     * 比较软件 Canvas 平移绘制与位图导出在裁剪边缘的像素差异。
     * 不透明像素、裁剪区域外的像素和位图尺寸必须完全一致；
     * 仅允许裁剪边缘的部分覆盖像素有微小舍入差异。
     */
    private fun assertMatchingPixelsAtClipBoundary(
        expected: Bitmap,
        actual: Bitmap,
        destination: android.graphics.RectF
    ) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        var edgeDifferences = 0
        for (y in 0 until expected.height) for (x in 0 until expected.width) {
            val a = expected.getPixel(x, y)
            val b = actual.getPixel(x, y)
            if (a == b) continue
            val inside = x >= destination.left && x < destination.right &&
                y >= destination.top && y < destination.bottom
            val edge = x == destination.left.toInt() || x == destination.right.toInt() - 1 ||
                y == destination.top.toInt() || y == destination.bottom.toInt() - 1
            assertTrue("Only partially covered clip-edge pixels may differ at ($x,$y)",
                inside && edge && Color.alpha(a) in 1..254 && Color.alpha(b) in 1..254)
            for (shift in intArrayOf(0, 8, 16, 24)) {
                val difference = kotlin.math.abs((a ushr shift and 255) - (b ushr shift and 255))
                assertTrue("Clip-edge channel delta exceeds 4 at ($x,$y)", difference <= 4)
            }
            edgeDifferences++
        }
        assertTrue("Unexpected number of clip-edge differences: $edgeDifferences", edgeDifferences <= 4)
    }

    @Test
    fun invalidLaterAvatarRejectsBeforePaintingAndNativeFallbackKeepsIdenticalGeometry() {
        val first = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val second = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        val raw = src("""{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[{"userName":"甲","avatarUrl":"https://example.invalid/a","text":"第一条","createTime":"","agreeAmount":0},{"userName":"乙","avatarUrl":"https://example.invalid/b","text":"第二条","createTime":"","agreeAmount":0}]}""")
        val plan = NativeReviewCardRenderer.prepare(raw, 400, 2000, paint(), Color.BLACK, Color.WHITE,
            avatarBitmaps = mapOf("https://example.invalid/a" to first, "https://example.invalid/b" to second))!!
        val expected = NativeReviewCardRenderer.prepare(raw, 400, 2000, paint(), Color.BLACK, Color.WHITE)!!.render()!!
        val target = Bitmap.createBitmap(400, plan.size.height, Bitmap.Config.ARGB_8888)
        val destination = android.graphics.RectF(0f, 0f, 400f, plan.size.height.toFloat())
        try {
            second.eraseColor(Color.BLUE)
            target.eraseColor(Color.MAGENTA)
            val canvas = android.graphics.Canvas(target)
            assertFalse(plan.drawTo(canvas, destination, false))
            assertEquals("Even the earlier valid avatar and card background must not paint", 400 * target.height,
                countPixels(target, 0 until 400, 0 until target.height) { it == Color.MAGENTA })
            target.eraseColor(Color.TRANSPARENT)
            first.recycle(); second.recycle()
            assertTrue(plan.drawTo(canvas, destination, true))
            assertTrue(target.sameAs(expected))
            assertNull("Direct placeholder drawing must not change export invalidation semantics", plan.render())
        } finally {
            if (!first.isRecycled) first.recycle()
            if (!second.isRecycled) second.recycle()
            expected.recycle(); target.recycle()
        }
    }

    @Test
    fun fourKindsRenderAtExactRequestedWidth() {
        val cards = listOf(
            """{"v":1,"kind":"godReview","text":"神评😀","paragraphId":"1"}""",
            """{"v":1,"kind":"authorReview","text":"作者评论\n完整第二行","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"https://example.invalid/a","text":"完整正文","groups":[{"name":"群","tips":"附加文案","number":"123","actionUrl":"https://example.invalid/join"}],"replyCount":3,"footer":"查看回复"}""",
            """{"v":1,"kind":"chapterSay","totalCount":3,"reviews":[{"userName":"读者","text":"本章说正文","createTime":"今天","agreeAmount":2}]}"""
        )
        cards.forEach { json ->
            val prepared = prepare(json, width = 397)!!
            assertEquals(397, prepared.size.width)
            val first = prepared.render()!!
            val second = prepared.render()!!
            assertEquals(prepared.size.height, first.height)
            assertEquals(397, first.width)
            assertEquals(first.width, second.width)
            first.recycle()
            second.recycle()
        }
    }

    @Test
    fun authorAndChapterSurfacesMatchReferenceDayAndNightPalettes() {
        val cards = listOf(
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":0,"footer":""}""",
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"","agreeAmount":0}]}"""
        )
        for (json in cards) {
            for ((background, expected) in listOf(
                Color.WHITE to Color.rgb(230, 236, 218),
                Color.rgb(127, 127, 127) to Color.rgb(44, 44, 46),
                Color.rgb(128, 128, 128) to Color.rgb(230, 236, 218)
            )) {
                val bitmap = NativeReviewCardRenderer.prepare(
                    src(json), 400, 2_000, paint(), Color.BLACK, background
                )!!.render()!!
                try {
                    assertEquals(expected, bitmap.getPixel(200, 5))
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    @Test
    fun summaryBodiesAndSurfacesMatchReferenceDayAndNightPalettes() {
        val themes = listOf(
            Triple(false, Color.WHITE, false),
            Triple(true, Color.WHITE, true),
            Triple(false, Color.BLACK, true),
            Triple(true, Color.BLACK, true),
            Triple(false, Color.rgb(127, 127, 127), true),
            Triple(false, Color.rgb(128, 128, 128), false),
        )
        for (kind in listOf("godReview", "authorReview")) {
            val raw = src("""{"v":1,"kind":"$kind","text":"评论正文","paragraphId":"1"}""")
            for ((nightTheme, background, nightPalette) in themes) {
                val surface = Color.parseColor(if (nightPalette) "#2c2c2e" else "#eaeede")
                val body = Color.parseColor(if (nightPalette) "#c7c7cc" else "#626552")
                val bitmap = NativeReviewCardRenderer.prepare(
                    raw, 400, 2_000, paint(), Color.MAGENTA, background,
                    isNightTheme = nightTheme,
                )!!.render()!!
                try {
                    assertEquals("$kind surface must match the reference palette", surface,
                        bitmap.getPixel(200, 12))
                    assertEquals("The pointer and card must share a surface color", surface,
                        bitmap.getPixel(80, 3))
                    assertTrue("$kind body must use the reference color despite the reader text color",
                        countPixels(bitmap, 15..384, 15 until bitmap.height - 5) { it == body } > 5)
                    assertEquals("Reader text color must not tint the summary card", 0,
                        countPixels(bitmap, 15..384, 15 until bitmap.height - 5) { it == Color.MAGENTA })
                } finally {
                    bitmap.recycle()
                }
            }
        }
    }

    @Test
    fun remoteAvatarBitmapIsDrawnInTheCircularHeader() {
        val avatarUrl = "https://example.invalid/avatar.png"
        val avatar = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"$avatarUrl","text":"正文","groups":[],"replyCount":0,"footer":""}"""
        val prepared = NativeReviewCardRenderer.prepare(
            src(json), 400, 2_000, paint(), Color.BLACK, Color.WHITE,
            avatarBitmaps = mapOf(avatarUrl to avatar),
        )!!
        val rendered = prepared.render()!!
        try {
            assertEquals(Color.RED, rendered.getPixel(35, 35))
        } finally {
            rendered.recycle()
            avatar.recycle()
        }
    }

    @Test
    fun expiredAvatarHasReusablePlaceholderPlanWithTheOriginalGeometryAndTypeface() {
        val url = "https://example.invalid/avatar.png"
        val avatar = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"$url","text":"完整正文","groups":[],"replyCount":0,"footer":""}"""
        val customPaint = paint().apply { typeface = Typeface.MONOSPACE; letterSpacing = 0.2f }
        val plan = NativeReviewCardRenderer.prepare(src(json), 400, 2000, customPaint,
            Color.BLACK, Color.WHITE, avatarBitmaps = mapOf(url to avatar))!!
        val expected = NativeReviewCardRenderer.prepare(src(json), 400, 2000, customPaint,
            Color.BLACK, Color.WHITE)!!.render()!!
        avatar.recycle()
        assertNull(plan.render())
        val fallback = plan.placeholderFallback!!
        assertEquals(plan.size, fallback.size)
        assertNotEquals(plan.cacheKey, fallback.cacheKey)
        customPaint.textSize *= 2
        try {
            repeat(2) {
                val rendered = fallback.render()!!
                try { assertTrue(rendered.sameAs(expected)) } finally { rendered.recycle() }
            }
        } finally { expected.recycle() }
    }

    @Test
    fun explicitNightThemeAndDarkBackgroundBothSelectTheNightPalette() {
        val raw = src("""{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[]}""")
        val plans = listOf(false to Color.WHITE, true to Color.WHITE, false to Color.BLACK, true to Color.BLACK)
            .map { (night, background) -> NativeReviewCardRenderer.prepare(
                raw, 400, 2_000, paint(), Color.BLACK, background, isNightTheme = night
            )!! }
        plans.forEachIndexed { index, plan ->
            val bitmap = plan.render()!!
            try {
                assertEquals(if (index == 0) Color.rgb(230, 236, 218) else Color.rgb(44, 44, 46),
                    bitmap.getPixel(200, 5))
            } finally { bitmap.recycle() }
        }
        assertNotEquals(plans[0].cacheKey, plans[1].cacheKey)
    }

    @Test
    fun invalidPreparedPlanMemoizesFailureBeforeAllocatingCardBitmap() {
        var validations = 0
        var allocations = 0
        var draws = 0
        val plan = NativeReviewCardRenderer.Prepared(
            size = android.util.Size(400, 80),
            cacheKey = "invalid-avatar",
            draw = { draws++ },
            isValid = { validations++; false },
            allocateBitmap = { width, height ->
                allocations++
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            },
        )

        repeat(5) { assertNull(plan.render()) }
        assertEquals("An invalid draw plan should only be checked once", 1, validations)
        assertEquals("Invalid plans must return before allocating the full card", 0, allocations)
        assertEquals("Invalid plans must not invoke drawing", 0, draws)
    }

    @Test
    fun avatarPixelUpdatesInvalidateThePreparedCardKey() {
        val url = "https://example.invalid/avatar.png"
        val avatar = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"$url","text":"正文","groups":[],"replyCount":0,"footer":""}"""
        val first = prepareWithAvatar(json, url, avatar)
        avatar.eraseColor(Color.BLUE)
        val second = prepareWithAvatar(json, url, avatar)
        try {
            assertNotEquals("Mutating a cached avatar must invalidate the full-card cache key", first.cacheKey, second.cacheKey)
            assertNull("An old plan must not draw new avatar pixels under its snapshot key", first.render())
            assertEquals("Unchanged avatar pixels must retain their cache key", second.cacheKey,
                prepareWithAvatar(json, url, avatar).cacheKey)
            val bitmap = second.render()!!
            try {
                assertEquals(Color.BLUE, bitmap.getPixel(35, 35))
            } finally {
                bitmap.recycle()
            }
        } finally {
            avatar.recycle()
        }
    }

    private fun prepareWithAvatar(json: String, url: String, avatar: Bitmap) =
        NativeReviewCardRenderer.prepare(
            src(json), 400, 2_000, paint(), Color.BLACK, Color.WHITE,
            avatarBitmaps = mapOf(url to avatar),
        )!!

    @Test
    fun nonSquareAvatarUsesACenteredSquareCrop() {
        val url = "https://example.invalid/wide.png"
        val avatar = Bitmap.createBitmap(12, 4, Bitmap.Config.ARGB_8888)
        for (y in 0..3) for (x in 0..11) avatar.setPixel(x, y,
            if (x in 4..7) Color.GREEN else Color.RED)
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"$url","text":"正文","groups":[],"replyCount":0,"footer":""}"""
        val plan = NativeReviewCardRenderer.prepare(src(json), 400, 2_000, paint(), Color.BLACK,
            Color.WHITE, avatarBitmaps = mapOf(url to avatar))!!
        val rendered = plan.render()!!
        try {
            assertEquals(Color.GREEN, rendered.getPixel(22, 35))
            assertEquals(Color.GREEN, rendered.getPixel(48, 35))
        } finally { rendered.recycle(); avatar.recycle() }
        assertNull("A reclaimed avatar must fall back rather than cache an initial under its old key", plan.render())
    }

    @Test
    fun authorBadgeUsesTheReferenceBlueRibbonAtTheTopRight() {
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":0,"footer":""}"""
        val bitmap = prepare(json)!!.render()!!
        try {
            val bluePixels = countPixels(bitmap, 300..399, 0..30) { color ->
                Color.blue(color) > Color.red(color) + 40 && Color.blue(color) > Color.green(color) + 10
            }
            assertTrue("The author ribbon must be visible in the top-right corner", bluePixels > 100)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun authorRibbonReachesTheOuterEdgeAndSharesTheCardCornerClip() {
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":0,"footer":""}"""
        for (radius in listOf(0.5f, 2f)) {
            val bitmap = prepare(json, template = NativeReviewCardTemplate.Config(cornerRadiusEm = radius))!!.render()!!
            try {
                assertEquals("The ribbon must not paint outside the rounded card", Color.TRANSPARENT,
                    bitmap.getPixel(399, 0))
                val edge = if (radius == 0.5f) bitmap.getPixel(398, 6) else bitmap.getPixel(390, 20)
                assertTrue("The ribbon must fill the top-right card edge without a surface-colored wedge",
                    Color.alpha(edge) > 0 && Color.blue(edge) > Color.red(edge) + 40 &&
                        Color.blue(edge) > Color.green(edge) + 10)
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun emptyAuthorBodyAndBlankOuterLinesDoNotReserveRows() {
        fun json(body: String, footer: String = "") = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":${com.google.gson.Gson().toJson(body)},"groups":[],"replyCount":0,"footer":${com.google.gson.Gson().toJson(footer)}}"""
        val empty = prepare(json(""))!!
        val blank = prepare(json(" \n\r\n\t", " \n\t"))!!
        val plain = prepare(json("正文"))!!
        val padded = prepare(json(" \n\r\n正文\n\t\n"))!!
        assertEquals(empty.size, blank.size)
        assertTrue("An empty body must not occupy a text row", empty.size.height < plain.size.height)
        assertEquals(plain.size, padded.size)
        val plainBitmap = plain.render()!!
        val paddedBitmap = padded.render()!!
        try {
            assertTrue("Removing only blank outer lines must preserve visible content", plainBitmap.sameAs(paddedBitmap))
        } finally {
            plainBitmap.recycle()
            paddedBitmap.recycle()
        }
    }

    @Test
    fun chapterBodiesKeepInternalParagraphBreaksButIgnoreBlankOuterLines() {
        fun json(body: String) = """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":${com.google.gson.Gson().toJson(body)},"createTime":"","agreeAmount":0}]}"""
        val compact = prepare(json("第一段\n第二段"))!!
        val separated = prepare(json("第一段\n\n第二段"))!!
        val padded = prepare(json("\r\n 第一段\r\n\r\n第二段\n\t"))!!
        val sameIndented = prepare(json(" 第一段\r\n\r\n第二段"))!!
        assertTrue("Intentional blank lines inside the body must remain", separated.size.height > compact.size.height)
        assertEquals(sameIndented.size, padded.size)
        val expected = sameIndented.render()!!
        val actual = padded.render()!!
        try {
            assertTrue("Outer-line cleanup must preserve first-line indentation and internal blank lines", expected.sameAs(actual))
        } finally {
            expected.recycle()
            actual.recycle()
        }
    }

    @Test
    fun chapterTotalAndLikesAreRightAlignedBesideTheirLeftHandLabels() {
        val json = """{"v":1,"kind":"chapterSay","totalCount":12345,"reviews":[{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":23}]}"""
        val bitmap = prepare(json)!!.render()!!
        try {
            assertTrue("The total belongs on the right of the chapter header",
                countPixels(bitmap, 240..384, 15..42) { it == Color.rgb(153, 153, 153) } > 5)
            assertTrue("Likes belong on the right of the comment footer",
                countPixels(bitmap, 300..384, bitmap.height - 50 until bitmap.height - 10) {
                    it == Color.rgb(102, 102, 102)
                } > 5)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun chapterTotalsAbove9999RenderTheSameReferenceCap() {
        fun render(total: Int) = prepare(
            """{"v":1,"kind":"chapterSay","totalCount":$total,"reviews":[]}"""
        )!!.render()!!
        val first = render(10_000)
        val second = render(999_999)
        val boundary = render(9_999)
        try {
            assertTrue("Counts above 9999 must use the same 9999+ display", first.sameAs(second))
            assertFalse("Exactly 9999 must not receive the overflow plus", first.sameAs(boundary))
        } finally {
            first.recycle()
            second.recycle()
            boundary.recycle()
        }
    }

    @Test
    fun reviewBadgesUseReferenceColorsAndPointUpward() {
        for ((kind, color) in listOf("godReview" to Color.rgb(76, 175, 80),
            "authorReview" to Color.rgb(134, 158, 254))) {
            val bitmap = prepare(
                """{"v":1,"kind":"$kind","text":"评论正文","paragraphId":"1"}"""
            )!!.render()!!
            try {
                assertTrue("The $kind badge must use its reference palette",
                    countPixels(bitmap, 15..120, 15 until bitmap.height - 5) { it == color } > 20)
                assertEquals("The pointer must leave the top edge transparent away from its tip",
                    Color.TRANSPARENT, bitmap.getPixel(200, 2))
                assertTrue("The reference pointer must rise above the rounded card",
                    Color.alpha(bitmap.getPixel(80, 2)) > 0)
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun zeroReplyAuthorCardDoesNotReserveAnEmptyReplyRow() {
        fun json(count: Int) = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":$count,"footer":""}"""
        assertTrue(prepare(json(1))!!.size.height > prepare(json(0))!!.size.height)
    }

    private fun countPixels(bitmap: Bitmap, xs: IntRange, ys: IntRange, matches: (Int) -> Boolean): Int {
        var count = 0
        for (y in ys) for (x in xs) if (matches(bitmap.getPixel(x, y))) count++
        return count
    }

    @Test
    fun heightLimitFallsBackInsteadOfTruncatingAuthorOrChapterText() {
        val text = List(100) { "全文必须保留" }.joinToString("\\n")
        for (json in listOf(
            """{"v":1,"kind":"authorReview","text":"$text","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"$text","groups":[],"replyCount":0,"footer":""}""",
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"$text","createTime":"","agreeAmount":0}]}"""
        )) {
            assertNotNull(prepare(json, maxHeight = 8_000))
            assertNull(prepare(json, maxHeight = 160))
        }
    }

    @Test
    fun groupTipsAndFooterArePartOfMeasurement() {
        val tips = List(40) { "群附加说明不省略" }.joinToString("\\n")
        val footer = List(40) { "作者末尾说明" }.joinToString("\\n")
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"短正文","groups":[{"name":"群","tips":"$tips","number":"123","actionUrl":""}],"replyCount":1,"footer":"$footer"}"""
        assertNotNull(prepare(json, maxHeight = 8_000))
        assertNull(prepare(json, maxHeight = 200))
    }

    @Test
    fun onlyGodReviewMayBeEllipsized() {
        val json = """{"v":1,"kind":"godReview","text":"${"神评摘要".repeat(300)}","paragraphId":"1"}"""
        assertNotNull(prepare(json, maxHeight = 120))
        assertNull(prepare(json, width = 2))
        assertNull(prepare(json, maxHeight = 1))
    }

    @Test
    fun planSnapshotsPaintAndKeysSeparateWidthThemeAndTypeface() {
        val raw = src("""{"v":1,"kind":"authorReview","text":"作者全文","paragraphId":"1"}""")
        val mutable = paint()
        fun plan(width: Int = 400, color: Int = Color.BLACK) =
            NativeReviewCardRenderer.prepare(raw, width, 2_000, mutable, color, Color.WHITE)!!
        val original = plan()
        assertEquals(original.cacheKey, plan().cacheKey)
        assertNotEquals(original.cacheKey, plan(width = 399).cacheKey)
        assertNotEquals(original.cacheKey, plan(color = Color.GRAY).cacheKey)
        mutable.textSize = 30f
        mutable.typeface = Typeface.MONOSPACE
        assertNotEquals(original.cacheKey, plan().cacheKey)
        val bitmap = original.render()!!
        assertEquals(original.size.height, bitmap.height)
        assertEquals(400, bitmap.width)
        bitmap.recycle()
    }

    @Test
    fun explicitDefaultTemplateMatchesImplicitDefaultPixels() {
        val raw = src("""{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"完整正文","groups":[{"name":"书友群","tips":"群说明","number":"00123","actionUrl":""}],"replyCount":3,"footer":"页尾"}""")
        val readerPaint = paint()
        val implicit = NativeReviewCardRenderer.prepare(raw, 400, 2_000, readerPaint, Color.BLACK, Color.WHITE)!!
        val explicit = NativeReviewCardRenderer.prepare(
            raw, 400, 2_000, readerPaint, Color.BLACK, Color.WHITE,
            NativeReviewCardTemplate.parse(NativeReviewCardTemplate.defaultJson())!!
        )!!
        assertEquals(implicit.size, explicit.size)
        assertEquals(implicit.cacheKey, explicit.cacheKey)
        val first = implicit.render()!!
        val second = explicit.render()!!
        try {
            assertTrue(first.sameAs(second))
        } finally {
            first.recycle()
            second.recycle()
        }
    }

    @Test
    fun customSpacingTextScalesAndAvatarVisibilityChangeMeasurement() {
        val text = List(8) { "完整正文需要按模板比例重新排版" }.joinToString("\\n")
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"$text","groups":[],"replyCount":3,"footer":""}"""
        val original = prepare(json)!!
        val larger = prepare(json, maxHeight = 8_000, template = NativeReviewCardTemplate.Config(
            paddingEm = 1.25f, gapEm = 0.8f, bodyTextScale = 1.5f, titleTextScale = 1.2f,
            detailTextScale = 1.1f, cornerRadiusEm = 1f
        ))!!
        assertTrue(larger.size.height > original.size.height)
        val withoutAvatar = prepare(json, template = NativeReviewCardTemplate.Config(showAvatar = false))!!
        assertTrue(withoutAvatar.size.height < original.size.height)
        assertNotEquals(original.cacheKey, withoutAvatar.cacheKey)
        val longTitle = prepare(json, template = NativeReviewCardTemplate.Config(
            authorSayTitle = "作家说标题需要完整显示".repeat(8)
        ))!!
        assertTrue(longTitle.size.height > original.size.height)
    }

    @Test
    fun completeTemplateSeparatesCacheEvenForFieldsUnusedByCurrentKind() {
        val json = """{"v":1,"kind":"authorReview","text":"完整正文","paragraphId":"1"}"""
        val defaults = NativeReviewCardTemplate.Config()
        val templates = listOf(
            defaults,
            defaults.copy(paddingEm = 1f), defaults.copy(gapEm = 1f), defaults.copy(cornerRadiusEm = 0f),
            defaults.copy(bodyTextScale = 1.1f), defaults.copy(titleTextScale = 1.1f), defaults.copy(detailTextScale = 1f),
            defaults.copy(showAvatar = false), defaults.copy(godReviewTitle = "精选"),
            defaults.copy(authorReviewTitle = "评论"), defaults.copy(authorSayTitle = "作者说"),
            defaults.copy(chapterSayTitle = "本章讨论"), defaults.copy(replyCount = "回复"),
            defaults.copy(groupNumber = "群"), defaults.copy(reviewDetails = "详情"), defaults.copy(reviewDetailsNoTime = "赞")
        )
        val plans = templates.map { prepare(json, template = it)!! }
        assertEquals(templates.size, plans.map { it.cacheKey }.toSet().size)
        assertEquals(plans.first().cacheKey, prepare(json, template = NativeReviewCardTemplate.parse(defaults.toJson())!!)!!.cacheKey)
        val square = plans[3].render()!!
        val round = plans.first().render()!!
        try {
            assertEquals(round.width, square.width)
            assertEquals(round.height, square.height)
            assertFalse(round.sameAs(square))
        } finally {
            square.recycle()
            round.recycle()
        }
    }

    @Test
    fun preparedTemplateAndPaintRemainSnapshotsAcrossReaderChanges() {
        val raw = src("""{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"完整正文","groups":[],"replyCount":3,"footer":""}""")
        val readerPaint = paint()
        var selected = NativeReviewCardTemplate.Config(authorSayTitle = "自定义标题", showAvatar = false)
        val original = NativeReviewCardRenderer.prepare(raw, 400, 2_000, readerPaint, Color.BLACK, Color.WHITE, selected)!!
        val before = original.render()!!
        selected = selected.copy(bodyTextScale = 1.5f, authorSayTitle = "新模板", showAvatar = true)
        readerPaint.textSize = 32f
        readerPaint.typeface = Typeface.MONOSPACE
        val changed = NativeReviewCardRenderer.prepare(raw, 400, 2_000, readerPaint, Color.BLACK, Color.WHITE, selected)!!
        assertNotEquals(original.cacheKey, changed.cacheKey)
        val after = original.render()!!
        try {
            assertTrue(before.sameAs(after))
        } finally {
            before.recycle()
            after.recycle()
        }
    }

    @Test
    fun customTemplatesKeepCompleteBodiesGroupsAndFooterOrFallBackAtExactHeight() {
        val text = List(24) { "完整正文不许裁切" }.joinToString("\\n")
        val groups = List(12) { "群附加说明必须保留" }.joinToString("\\n")
        val footer = List(12) { "作者页尾说明必须保留" }.joinToString("\\n")
        val cards = listOf(
            """{"v":1,"kind":"authorReview","text":"$text","paragraphId":"1"}""",
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"$text","groups":[{"name":"书友群","tips":"$groups","number":"00123","actionUrl":""}],"replyCount":3,"footer":"$footer"}""",
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"$text","createTime":"今天","agreeAmount":3}]}"""
        )
        val templates = listOf(
            NativeReviewCardTemplate.Config(bodyTextScale = 0.75f, showAvatar = false),
            NativeReviewCardTemplate.Config(bodyTextScale = 1.5f, titleTextScale = 1.3f, detailTextScale = 1.2f),
            NativeReviewCardTemplate.Config(paddingEm = 0f, gapEm = 4f, showAvatar = false)
        )
        for (template in templates) {
            for (json in cards) {
                val full = prepare(json, maxHeight = 8_000, template = template)!!
                assertNotNull(prepare(json, maxHeight = full.size.height, template = template))
                assertNull(prepare(json, maxHeight = full.size.height - 1, template = template))
                assertNull(prepare(json, maxHeight = 120, template = template))
            }
        }
    }

    @Test
    fun collapsedOrNonFinitePaintFallsBackWithoutChangingReaderPaint() {
        val raw = src("""{"v":1,"kind":"authorReview","text":"必须可见全文","paragraphId":"1"}""")
        val collapsed = paint().apply { textScaleX = 0f }
        assertNull(NativeReviewCardRenderer.prepare(raw, 400, 2_000, collapsed, Color.BLACK, Color.WHITE))
        assertEquals(0f, collapsed.textScaleX, 0f)
        val skewed = paint().apply { textSkewX = 20f }
        assertNull(NativeReviewCardRenderer.prepare(raw, 400, 2_000, skewed, Color.BLACK, Color.WHITE))
        assertEquals(20f, skewed.textSkewX, 0f)
    }

    @Test
    fun badMetadataAndInvalidGeometryFallBack() {
        assertNull(NativeReviewCardRenderer.prepare("svg,{\"nativeCard\":false}", 400, 2_000, paint(), Color.BLACK, Color.WHITE))
        val json = """{"v":1,"kind":"godReview","text":"短评","paragraphId":"1"}"""
        assertNull(prepare(json, width = 0))
        assertNull(prepare(json, maxHeight = 0))
    }
}
