package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.utils.SvgUtils
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File

@RunWith(AndroidJUnit4::class)
class ParagraphBubbleTemplateAndroidTest {

    @Test
    fun androidIcuInitializesTemplatesAndRendersBuiltinBubbleWithOptionalAudioBadge() {
        val builtin = BubblePackageManager.builtinConfig()
        assertEquals(BubblePackageManager.BUILTIN_DIR_NAME, builtin.dirName)
        assertEquals(
            NativeReviewCardTemplate.Config(),
            NativeReviewCardTemplate.parse(builtin.nativeReviewTemplate)
        )

        val withoutAudio = ParagraphBubbleTemplate.render(
            builtin.svgTemplate,
            text = "8",
            color = "#808080",
            badgeText = ParagraphBubbleTemplate.badgeText(emptyMap())
        )
        val withoutAudioDocument = Jsoup.parse(withoutAudio, "", Parser.xmlParser())
        assertEquals("8", withoutAudioDocument.selectFirst("text")?.text())
        assertNull(withoutAudioDocument.selectFirst("circle"))
        assertPlatformSvg(withoutAudio)

        val withAudio = ParagraphBubbleTemplate.render(
            builtin.svgTemplate,
            text = "8",
            color = "#808080",
            badgeText = ParagraphBubbleTemplate.badgeText(mapOf("hasAudio" to "true"))
        )
        val withAudioDocument = Jsoup.parse(withAudio, "", Parser.xmlParser())
        assertEquals("8", withAudioDocument.selectFirst("text")?.text())
        assertEquals("none", withAudioDocument.selectFirst("svg[data-audio-badge] > circle")?.attr("fill"))
        assertTrue(withAudioDocument.select("svg[data-audio-badge] path").isNotEmpty())
        assertPlatformSvg(withAudio)
    }

    @Test
    fun referenceTypeBadgesRenderDistinctPathsAndCutOutTheUnderlyingBubble() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="-20 -30 1024 1024"><rect x="-20" y="-30" width="1024" height="1024" fill="#cc0033"/></svg>"""
        val bitmaps = (1..2).map { type ->
            val svg = ParagraphBubbleTemplate.render(template, "8", "#cc0033",
                badgeColor = "#0066cc", badgeType = type)
            SvgUtils.createBitmap(ByteArrayInputStream(svg.toByteArray()), 64, 64)!!
        }
        try {
            bitmaps.forEach { bitmap ->
                assertEquals(Color.rgb(204, 0, 51), bitmap.getPixel(10, 50))
                assertEquals("The mask must leave a transparent gap around the badge", 0,
                    Color.alpha(bitmap.getPixel(42, 9)))
                var badgePixels = 0
                for (y in 0..23) for (x in 40..63) {
                    if (bitmap.getPixel(x, y) == Color.rgb(0, 102, 204)) badgePixels++
                }
                assertTrue("The SVG path must be painted on Android", badgePixels > 20)
            }
            assertTrue("Check and user badge paths must produce different pixels", !bitmaps[0].sameAs(bitmaps[1]))
        } finally {
            bitmaps.forEach { it.recycle() }
        }
    }

    @Test
    fun physicalDimensionsWithoutAViewBoxKeepTheBubbleAndBadgeVisible() {
        for (dimension in listOf("1in", "2.54cm", "25.4mm", "72pt", "6pc", "96px", "96")) {
            val template = """<svg xmlns="http://www.w3.org/2000/svg" width="$dimension" height="$dimension"><rect width="96" height="96" fill="#cc0033"/></svg>"""
            val svg = ParagraphBubbleTemplate.render(template, "8", "#cc0033", badgeColor = "#0066cc", badgeType = 1)
            val bitmap = SvgUtils.createBitmap(ByteArrayInputStream(svg.toByteArray()), 64, 64)!!
            try {
                // SvgUtils uses integer downsampling; a 96px source can remain 96px for a 64px bound.
                fun pixel(x: Int, y: Int) = bitmap.getPixel(x * bitmap.width / 64, y * bitmap.height / 64)
                assertEquals(dimension, Color.rgb(204, 0, 51), pixel(10, 50))
                assertEquals(dimension, 0, Color.alpha(pixel(42, 9)))
                assertEquals(dimension, Color.rgb(0, 102, 204), pixel(55, 3))
            } finally { bitmap.recycle() }
        }
    }

    @Test
    fun audioTemplatesRenderCustomPathsAndTransparentMaskOnAndroid() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024"><rect width="1024" height="1024" fill="#cc0033"/></svg>"""
        val custom = """<svg width="32px" height="16px"><rect width="32" height="16" fill="${'$'}{badgeColor}"/></svg>"""
        val defaultBitmap = ParagraphBubbleRenderer.renderBitmap(
            template, "8", "#cc0033", "♪", "#0066cc", width = 128, height = 128,
        )!!
        val customBitmap = ParagraphBubbleRenderer.renderBitmap(
            template, "8", "#cc0033", "♪", "#0066cc",
            audioBadgeSvgTemplate = custom, width = 128, height = 128,
        )!!
        try {
            for (bitmap in listOf(defaultBitmap, customBitmap)) {
                assertEquals(Color.rgb(204, 0, 51), bitmap.getPixel(10, 100))
                assertEquals("The enlarged mask must keep a transparent gap around the badge", 0,
                    Color.alpha(bitmap.getPixel(101, 1)))
            }
            assertEquals(Color.rgb(0, 102, 204), defaultBitmap.getPixel(104, 4))
            assertEquals(Color.rgb(0, 102, 204), customBitmap.getPixel(100, 25))
            assertTrue(!defaultBitmap.sameAs(customBitmap))
        } finally {
            defaultBitmap.recycle()
            customBitmap.recycle()
        }
    }

    @Test
    fun invalidPlatformAudioTemplateFallsBackToDefaultBadge() {
        val template = BubblePackageManager.builtinConfig().svgTemplate
        val expected = ParagraphBubbleRenderer.renderBitmap(template, "8", "#808080", "♪", width = 64, height = 64)!!
        val actual = ParagraphBubbleRenderer.renderBitmap(
            template, "8", "#808080", "♪",
            audioBadgeSvgTemplate = """<svg viewBox="0 0 10 10"><circle r="oops"/></svg>""",
            width = 64, height = 64,
        )
        try {
            assertNotNull(actual)
            assertTrue("An invalid imported badge must not replace the whole bubble with an error", expected.sameAs(actual))
        } finally {
            expected.recycle()
            actual?.recycle()
        }
    }

    @Test
    fun enlargedAudioBadgeKeepsWaveAndThirteenVisibleOnUserCircleAt64And128Pixels() {
        // Keep the user's geometry; distinguish the text so the mask cannot silently erase a digit.
        val template = """<svg viewBox="0 0 1024 1024" xmlns="http://www.w3.org/2000/svg" width="200" height="200"><path d="M475.9552 42.00448A473.55904 473.55904 0 0 0 41.55392 475.40224a466.51392 466.51392 0 0 0 43.8272 237.01504 114.05312 114.05312 0 0 1 7.45472 79.9744l-34.816 123.78112C45.9776 948.69504 61.44 983.04 99.06176 983.04h401.69472c256.47104 0 474.19392-200.21248 482.03776-456.45824A471.38816 471.38816 0 0 0 475.9552 42.00448zM904.37632 518.144c-3.3792 216.1664-187.12576 386.39616-403.456 386.39616H147.1488l24.10496-88.61696a181.47328 181.47328 0 0 0-11.18208-129.024 390.26688 390.26688 0 0 1-39.91552-208.896 392.86784 392.86784 0 0 1 784.22016 40.1408z" fill="${'$'}{color}"/><text x="510" y="650" font-family="Arial, sans-serif" text-anchor="middle" dominant-baseline="middle" font-size="425" fill="#ff0000" stroke="null">${'$'}{num}</text></svg>"""
        val withoutBadge = ParagraphBubbleTemplate.render(template, "13", "#808080")
        val afterSvg = ParagraphBubbleTemplate.render(template, "13", "#808080", "♪", "#0066cc")
        val beforeSvg = restorePreviousAudioBadgeGeometry(afterSvg)
        for (side in listOf(64, 128)) {
            val baseline = renderAtExactSize(withoutBadge, side)
            val before = renderAtExactSize(beforeSvg, side)
            val after = renderAtExactSize(afterSvg, side)
            try {
                // Save before assertions so a failing run still has the exact pixels to inspect.
                savePng(before, "paragraph-audio-circle-before-$side.png")
                savePng(after, "paragraph-audio-circle-after-$side.png")
                savePng(baseline, "paragraph-audio-circle-no-badge-$side.png")

                val oldBounds = badgePixelBounds(before)
                val newBounds = badgePixelBounds(after)
                assertTrue("$side: badge must become wider", newBounds.width() > oldBounds.width())
                assertTrue("$side: badge must become taller", newBounds.height() > oldBounds.height())
                val oldArea = badgePixelCount(before)
                val newArea = badgePixelCount(after)
                assertTrue("$side: badge area must visibly grow ($oldArea -> $newArea)",
                    newArea > oldArea * 1.15)
                assertTrue("$side: leave a full transparent row above the badge", newBounds.top >= 1)
                assertTrue("$side: leave a full transparent column to its right", newBounds.right < side)
                assertTrue("$side: top arc must be present", hasBadgeNear(after, 818, 35))
                assertTrue("$side: right arc must be present", hasBadgeNear(after, 991, 206))

                // Both scanlines stay strictly inside the rings, so only the five wave bars count.
                val oldWave = waveScanline(before, 800, 200, 110)
                val newWave = waveScanline(after, 818, 206, 130)
                assertEquals("$side: all five waveform bars must remain distinguishable", 5,
                    newWave.second)
                assertTrue("$side: waveform strokes must also grow (${oldWave.first} -> ${newWave.first})",
                    newWave.first > oldWave.first)
                assertDigitPixelsPreserved(baseline, after)
            } finally {
                baseline.recycle()
                before.recycle()
                after.recycle()
            }
        }
    }

    private fun restorePreviousAudioBadgeGeometry(svg: String): String {
        val document = Jsoup.parse(svg, "", Parser.xmlParser())
        val badge = requireNotNull(document.selectFirst("svg[data-audio-badge]"))
        badge.attr("x", "635").attr("y", "35").attr("width", "330").attr("height", "330")
        badge.children().first { it.tagName() == "svg" }
            .attr("x", "82.5").attr("y", "82.5").attr("width", "165").attr("height", "165")
        requireNotNull(document.selectFirst("mask > circle"))
            .attr("cx", "800").attr("cy", "200").attr("r", "200")
        document.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).prettyPrint(false)
        return document.outerHtml()
    }

    private fun renderAtExactSize(svg: String, side: Int): Bitmap {
        val document = Jsoup.parse(svg, "", Parser.xmlParser())
        // SvgUtils integer-downsamples physical dimensions; a 200px source otherwise stays 200px
        // for a 128px request. Change only the viewport size, retaining the full 1024-unit geometry.
        requireNotNull(document.selectFirst("svg"))
            .attr("width", side.toString()).attr("height", side.toString())
        document.outputSettings().syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml).prettyPrint(false)
        return requireNotNull(SvgUtils.createBitmap(ByteArrayInputStream(document.outerHtml().toByteArray()), side, side))
            .also {
                assertEquals(side, it.width)
                assertEquals(side, it.height)
            }
    }

    private fun isBadgePixel(pixel: Int): Boolean = Color.alpha(pixel) >= 128 &&
        Color.red(pixel) < 32 && Color.green(pixel) in 70..140 && Color.blue(pixel) > 160

    private fun badgePixelBounds(bitmap: Bitmap): Rect {
        val bounds = Rect()
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (isBadgePixel(bitmap.getPixel(x, y))) bounds.union(x, y, x + 1, y + 1)
        }
        assertTrue("The blue badge must render", !bounds.isEmpty)
        return bounds
    }

    private fun badgePixelCount(bitmap: Bitmap): Int {
        var count = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (isBadgePixel(bitmap.getPixel(x, y))) count++
        }
        return count
    }

    private fun hasBadgeNear(bitmap: Bitmap, svgX: Int, svgY: Int): Boolean {
        val centerX = svgX * bitmap.width / 1024
        val centerY = svgY * bitmap.height / 1024
        return (centerY - 1..centerY + 1).any { y ->
            (centerX - 1..centerX + 1).any { x ->
                x in 0 until bitmap.width && y in 0 until bitmap.height &&
                    isBadgePixel(bitmap.getPixel(x, y))
            }
        }
    }

    private fun waveScanline(bitmap: Bitmap, cx: Int, cy: Int, radius: Int): Pair<Int, Int> {
        val y = cy * bitmap.height / 1024
        var pixels = 0
        var runs = 0
        var inBar = false
        for (x in (cx - radius) * bitmap.width / 1024..(cx + radius) * bitmap.width / 1024) {
            val painted = isBadgePixel(bitmap.getPixel(x, y))
            if (painted) {
                pixels++
                if (!inBar) runs++
            }
            inBar = painted
        }
        return pixels to runs
    }

    private fun assertDigitPixelsPreserved(baseline: Bitmap, after: Bitmap) {
        var digitPixels = 0
        for (y in 0 until baseline.height) for (x in 0 until baseline.width) {
            val pixel = baseline.getPixel(x, y)
            if (Color.alpha(pixel) < 64 || Color.red(pixel) < 200 ||
                Color.green(pixel) > 32 || Color.blue(pixel) > 32) continue
            digitPixels++
            val actual = after.getPixel(x, y)
            assertTrue("${baseline.width}: the mask erased digit 13 at ($x, $y)",
                Color.red(actual) >= 200 && Color.green(actual) <= 32 && Color.blue(actual) <= 32 &&
                    Color.alpha(actual) >= Color.alpha(pixel) - 2)
        }
        assertTrue("Digit comparison must contain real text pixels", digitPixels > 10)
    }

    private fun savePng(bitmap: Bitmap, name: String) {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(cacheDir, name).outputStream().use { output ->
            assertTrue("Write $name", bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
        }
    }

    private fun assertPlatformSvg(svg: String) {
        val bitmap = SvgUtils.createBitmap(ByteArrayInputStream(svg.toByteArray()), 64, 64)
        assertNotNull(bitmap)
        bitmap?.let {
            assertEquals(64, it.width)
            assertEquals(64, it.height)
            it.recycle()
        }
    }
}
