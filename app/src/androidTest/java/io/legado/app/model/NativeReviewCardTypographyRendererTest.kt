package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.text.TextPaint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeReviewCardTypographyRendererTest {
    private val cards = listOf(
        """{"v":1,"kind":"godReview","text":"神评正文保持原标签与上尖角","paragraphId":"1"}""",
        """{"v":1,"kind":"authorReview","text":"作者评论完整正文\n第二行必须保留","paragraphId":"1"}""",
        """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"作者正文\n第二行正文","groups":[{"name":"读者群","tips":"群说明\n群说明第二行","number":"123456","actionUrl":""}],"replyCount":3,"footer":"页尾第一行\n页尾第二行"}""",
        """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[{"userName":"读者","text":"本章正文\n第二行正文","createTime":"今天","agreeAmount":3}]}"""
    )
    private val defaults = NativeReviewCardTypography.Config()
    private val shortCards = cards.map { it.replace("\\n", " ") }

    private fun allParagraphSpacing(dp: Float) = NativeReviewCardTypography.Config(
        defaults.styles.mapValues { (_, style) -> style.copy(paragraphSpacingDp = dp) }
    )

    private fun prepare(json: String, config: NativeReviewCardTypography.Config? = defaults,
        density: Float = 1.25f, maxHeight: Int = 10_000, paragraphDensity: Float = 1f,
        template: NativeReviewCardTemplate.Config = NativeReviewCardTemplate.Config(),
        paint: TextPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 20f },
        night: Boolean = false
    ): NativeReviewCardRenderer.Prepared? = NativeReviewCardRenderer.prepare(
        "native://review,{\"nativeCard\":\"${json.encodeUtf8().base64()}\"}",
        720, maxHeight, paint, if (night) Color.WHITE else Color.BLACK,
        if (night) Color.BLACK else Color.WHITE, template, isNightTheme = night,
        typography = config, scaledDensity = density, density = paragraphDensity
    )

    @Test
    fun nullTypographyKeepsLegacyGapsWhileMigratedZeroCompactsOnlyStackedCards() {
        val templates = listOf(NativeReviewCardTemplate.Config(),
            NativeReviewCardTemplate.Config(bodyTextScale = 1.5f, titleTextScale = 1.25f, detailTextScale = .75f))
        for (template in templates) for ((index, card) in cards.withIndex()) {
            val config = NativeReviewCardTypography.fromLegacy(16f, template)
            val bodySp = 16f * template.bodyTextScale
            for (item in NativeReviewCardTypography.Item.values()) {
                val expectedSp = when (item) {
                    NativeReviewCardTypography.Item.GOD_REVIEW_LABEL,
                    NativeReviewCardTypography.Item.AUTHOR_REVIEW_LABEL,
                    NativeReviewCardTypography.Item.AUTHOR_SAY_TITLE,
                    NativeReviewCardTypography.Item.CHAPTER_SAY_TITLE,
                    NativeReviewCardTypography.Item.CHAPTER_SAY_USER_NAME -> bodySp * template.titleTextScale
                    NativeReviewCardTypography.Item.AUTHOR_SAY_REPLY,
                    NativeReviewCardTypography.Item.AUTHOR_SAY_FOOTER,
                    NativeReviewCardTypography.Item.CHAPTER_SAY_TOTAL_COUNT,
                    NativeReviewCardTypography.Item.CHAPTER_SAY_TIME,
                    NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES -> bodySp * template.detailTextScale
                    NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE -> bodySp * template.titleTextScale * .8f * .95f
                    else -> bodySp
                }
                assertEquals(item.jsonKey, expectedSp, config[item].sizeSp, 0f)
                assertEquals(1f, config[item].lineSpacingMultiplier, 0f)
                assertEquals(0f, config[item].paragraphSpacingDp, 0f)
            }
            val legacy = prepare(card, null, template = template)!!
            val migrated = prepare(card, config, template = template)!!
            val boundaries = listOf(0, 0, 6, 3)[index]
            val oldGap = kotlin.math.ceil(20f * template.bodyTextScale * template.gapEm).toInt()
            assertEquals(card, migrated.size.height + boundaries * oldGap, legacy.size.height)
            assertEquals(legacy.size.width, migrated.size.width)
            val before = legacy.render()!!
            val after = migrated.render()!!
            try {
                if (boundaries == 0) assertTrue("Single-row Review keeps its legacy pixels", before.sameAs(after))
                else assertFalse("Explicit zero removes the old inter-block gaps", before.sameAs(after))
            } finally { before.recycle(); after.recycle() }
        }
    }

    @Test
    fun everyItemAndSpacingSeparatesTheCacheAndUnrelatedKindsKeepTheirPixels() {
        for (item in NativeReviewCardTypography.Item.values()) {
            val index = listOf("godReview", "authorReview", "authorSay", "chapterSay").indexOf(item.kind)
            val original = prepare(cards[index])!!
            val size = defaults.withStyle(item, defaults[item].copy(sizeSp = defaults[item].sizeSp + 2f))
            val spacing = defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = 1.4f))
            assertNotEquals(item.jsonKey, original.cacheKey, prepare(cards[index], size)!!.cacheKey)
            assertNotEquals(item.jsonKey, original.cacheKey, prepare(cards[index], spacing)!!.cacheKey)
            val paragraphs = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = 12f))
            assertNotEquals(item.jsonKey, original.cacheKey, prepare(cards[index], paragraphs)!!.cacheKey)
            val other = cards[(index + 1) % cards.size]
            val before = prepare(other)!!.render()!!
            val after = prepare(other, size)!!.render()!!
            try { assertTrue(item.jsonKey, before.sameAs(after)) } finally { before.recycle(); after.recycle() }
        }
    }

    @Test
    fun footerSpacingAndSizeChangeFullMeasurementAndExactHeightFallback() {
        val card = cards[2]
        val original = prepare(card)!!
        val item = NativeReviewCardTypography.Item.AUTHOR_SAY_FOOTER
        val changed = defaults.withStyle(item, NativeReviewCardTypography.Style(27f, 1.8f))
        val full = prepare(card, changed)!!
        assertTrue(full.size.height > original.size.height)
        assertNotNull(prepare(card, changed, maxHeight = full.size.height))
        assertNull(prepare(card, changed, maxHeight = full.size.height - 1))
        // An absent group cannot change unrelated author title/body measurement or pixels.
        val noGroups = card.replace("[{\"name\":\"读者群\",\"tips\":\"群说明\\n群说明第二行\",\"number\":\"123456\",\"actionUrl\":\"\"}]", "[]")
        val group = NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME
        val before = prepare(noGroups)!!.render()!!
        val after = prepare(noGroups, defaults.withStyle(group, NativeReviewCardTypography.Style(40f, 2f)))!!.render()!!
        try { assertTrue(before.sameAs(after)) } finally { before.recycle(); after.recycle() }
    }

    @Test
    fun spUsesSuppliedDensityAndPreparedDrawingMatchesExportSnapshot() {
        val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 20f }
        val plan = prepare(cards[2], paint = paint)!!
        val export = plan.render()!!
        paint.textSize = 60f
        val direct = Bitmap.createBitmap(plan.size.width, plan.size.height, Bitmap.Config.ARGB_8888)
        try {
            assertTrue(plan.drawTo(Canvas(direct), RectF(0f, 0f, direct.width.toFloat(), direct.height.toFloat()), false))
            assertTrue(export.sameAs(direct))
            assertEquals(plan.size, prepare(cards[2], paint = paint)!!.size)
            assertTrue(prepare(cards[2], density = 2f)!!.size.height > plan.size.height)
        } finally { export.recycle(); direct.recycle() }
    }

    @Test
    fun everyTypographyItemChangesItsOwnCardPixels() {
        for (item in NativeReviewCardTypography.Item.values()) {
            val index = listOf("godReview", "authorReview", "authorSay", "chapterSay").indexOf(item.kind)
            val changed = defaults.withStyle(item, defaults[item].copy(sizeSp = defaults[item].sizeSp + 2f))
            val before = prepare(cards[index])!!.render()!!
            val after = prepare(cards[index], changed)!!.render()!!
            try { assertFalse(item.jsonKey, before.sameAs(after)) } finally { before.recycle(); after.recycle() }
        }
    }

    @Test
    fun mixedGroupLineAcceptsCompactAndExpandedSpacing() {
        val card = cards[2].replace("群说明第二行", "群说明第二行 ".repeat(24))
        val item = NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS
        val normal = prepare(card)!!
        val compact = prepare(card, defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = .8f)))!!
        val expanded = prepare(card, defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = 1.8f)))!!
        assertTrue("Compact group spacing must change actual measured height", compact.size.height < normal.size.height)
        assertTrue(expanded.size.height > normal.size.height)
        assertNotNull(prepare(card, defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = .8f)), maxHeight = compact.size.height))
    }

    @Test
    fun customChapterMetadataKeepsIndependentTimeAndLikeFonts() {
        val template = NativeReviewCardTemplate.Config(
            reviewDetails = "时间${'$'}{time} / ${'$'}{agreeAmount}赞 / ${'$'}{time}"
        )
        val original = prepare(cards[3], template = template)!!.render()!!
        try {
            for (item in listOf(NativeReviewCardTypography.Item.CHAPTER_SAY_TIME, NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES)) {
                val changed = defaults.withStyle(item, defaults[item].copy(sizeSp = 27f))
                val actual = prepare(cards[3], changed, template = template)!!.render()!!
                try { assertFalse(item.jsonKey, original.sameAs(actual)) } finally { actual.recycle() }
            }
        } finally { original.recycle() }
    }

    @Test
    fun ribbonKeepsLargeSpSizesInsteadOfFittingBothToTheSameBand() {
        val item = NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE
        val medium = prepare(cards[2], defaults.withStyle(item, NativeReviewCardTypography.Style(40f)))!!
        val large = prepare(cards[2], defaults.withStyle(item, NativeReviewCardTypography.Style(80f)))!!
        assertTrue("The ribbon must reserve room for its actual SP size", large.size.height > medium.size.height)
        val before = medium.render()!!
        val after = large.render()!!
        try { assertFalse(before.sameAs(after)) } finally { before.recycle(); after.recycle() }
        assertNotNull(prepare(cards[2], defaults.withStyle(item, NativeReviewCardTypography.Style(80f)), maxHeight = large.size.height))
        assertNull(prepare(cards[2], defaults.withStyle(item, NativeReviewCardTypography.Style(80f)), maxHeight = large.size.height - 1))
    }

    @Test
    fun paragraphSpacingAddsExactDpOnlyAtExplicitBodyBoundaries() {
        val cases = listOf(
            cards[1] to NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY,
            cards[2] to NativeReviewCardTypography.Item.AUTHOR_SAY_BODY,
            cards[3] to NativeReviewCardTypography.Item.CHAPTER_SAY_BODY
        )
        for ((card, item) in cases) for (lineSpacing in listOf(.8f, 1f, 1.4f, 2f)) {
            val base = defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = lineSpacing))
            val spaced = base.withStyle(item, base[item].copy(paragraphSpacingDp = 12f))
            val original = prepare(card, base, paragraphDensity = 2f)!!
            val actual = prepare(card, spaced, paragraphDensity = 2f)!!
            val boundaries = if (item == NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY) 1 else 2
            assertEquals("${item.jsonKey}/$lineSpacing", original.size.height + boundaries * 24, actual.size.height)
            assertNotNull(prepare(card, spaced, maxHeight = actual.size.height, paragraphDensity = 2f))
            assertNull(prepare(card, spaced, maxHeight = actual.size.height - 1, paragraphDensity = 2f))
        }
    }

    @Test
    fun paragraphSpacingLeavesSoftWrapsAndFinalParagraphWithoutExtraGap() {
        val item = NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY
        val spaced = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = 12f))
        val soft = """{"v":1,"kind":"authorReview","text":"${"自动折行内容".repeat(80)}","paragraphId":"1"}"""
        val before = prepare(soft)!!.render()!!
        val after = prepare(soft, spaced)!!.render()!!
        try { assertTrue("Wrapping alone is not a paragraph break", before.sameAs(after)) }
        finally { before.recycle(); after.recycle() }
        for (lineSpacing in listOf(.8f, 1f, 1.4f, 2f)) for ((text, gaps) in listOf("第一段\\n第二段" to 1, "第一段\\r\\n第二段" to 1,
            "第一段\\n\\n第三段" to 2, "第一段\\n第二段\\n" to 1)) {
            val card = """{"v":1,"kind":"authorReview","text":"$text","paragraphId":"1"}"""
            val base = defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = lineSpacing))
            val withSpacing = base.withStyle(item, base[item].copy(paragraphSpacingDp = 12f))
            val plain = prepare(card, base)!!
            val actual = prepare(card, withSpacing)!!
            assertEquals("$text/$lineSpacing", plain.size.height + gaps * 12, actual.size.height)
        }
        // This existing card is deliberately a single-line summary, even with newlines in its data.
        val summary = cards[0].replace("神评正文保持原标签与上尖角", "第一段\\n第二段")
        val summaryStyle = defaults.withStyle(NativeReviewCardTypography.Item.GOD_REVIEW_BODY,
            defaults[NativeReviewCardTypography.Item.GOD_REVIEW_BODY].copy(paragraphSpacingDp = 96f))
        val summaryBefore = prepare(summary)!!.render()!!
        val summaryAfter = prepare(summary, summaryStyle)!!.render()!!
        try { assertTrue(summaryBefore.sameAs(summaryAfter)) }
        finally { summaryBefore.recycle(); summaryAfter.recycle() }
    }

    @Test
    fun mixedRowParagraphSpacingBelongsToTheItemContainingTheBreak() {
        val card = cards[2]
        val tips = NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS
        val name = NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME
        val actual = prepare(card, defaults.withStyle(tips, defaults[tips].copy(paragraphSpacingDp = 12f)))!!
        val original = prepare(card)!!
        assertEquals("Tips owns one LF and the row's after-gap", original.size.height + 24, actual.size.height)
        val nameSpacing = defaults.withStyle(name, defaults[name].copy(paragraphSpacingDp = 12f))
        assertEquals("Name has no LF but owns the row's after-gap", original.size.height + 12,
            prepare(card, nameSpacing)!!.size.height)
        val both = nameSpacing.withStyle(tips, defaults[tips].copy(paragraphSpacingDp = 12f))
        assertEquals("A mixed row takes max, never the sum", actual.size, prepare(card, both)!!.size)
        val largerName = both.withStyle(name, defaults[name].copy(paragraphSpacingDp = 20f))
        assertEquals("Only the newline owner contributes inside the row", original.size.height + 12 + 20,
            prepare(card, largerName)!!.size.height)
        val compact = defaults.withStyle(tips, defaults[tips].copy(lineSpacingMultiplier = .8f))
        val compactSpacing = compact.withStyle(tips, compact[tips].copy(paragraphSpacingDp = 9f))
        assertEquals(prepare(card, compact)!!.size.height + 18, prepare(card, compactSpacing)!!.size.height)
    }

    @Test
    fun mixedTemplateBoundaryUsesTheItemOwningTheNewline() {
        val item = NativeReviewCardTypography.Item.CHAPTER_SAY_TIME
        val template = NativeReviewCardTemplate.Config(reviewDetails = "${'$'}{time}\n${'$'}{agreeAmount}")
        for (lineSpacing in listOf(.8f, 1f, 1.4f, 2f)) {
            val base = defaults.withStyle(item, defaults[item].copy(lineSpacingMultiplier = lineSpacing))
            val spaced = base.withStyle(item, base[item].copy(paragraphSpacingDp = 12f))
            val original = prepare(cards[3], base, template = template, paragraphDensity = 2f)!!
            val actual = prepare(cards[3], spaced, template = template, paragraphDensity = 2f)!!
            assertEquals("A newline ending its own span must still own the paragraph gap",
                original.size.height + 24, actual.size.height)
        }
    }

    @Test
    fun paragraphDensityAffectsMeasurementAndCacheIndependentlyOfFontDensity() {
        val item = NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY
        val spaced = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = 12f))
        val small = prepare(cards[1], spaced, paragraphDensity = 1f)!!
        val large = prepare(cards[1], spaced, paragraphDensity = 2f)!!
        assertEquals(small.size.height + 12, large.size.height)
        assertNotEquals(small.cacheKey, large.cacheKey)
        for (invalid in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(prepare(cards[1], spaced, paragraphDensity = invalid))
        }
    }

    @Test
    fun allNineteenItemsUseExactZeroTwoAndTwelveDpWithoutLegacyVerticalGaps() {
        assertEquals(19, defaults.styles.size)
        // Seven author blocks plus three internal LF; four chapter blocks plus one internal LF.
        val boundaries = listOf(0, 1, 9, 4)
        for ((index, card) in cards.withIndex()) for (density in listOf(1f, 1.25f, 2f)) {
            val zero = prepare(card, allParagraphSpacing(0f), paragraphDensity = density)!!
            for (dp in listOf(0f, 2f, 12f)) {
                val config = allParagraphSpacing(dp)
                val actual = prepare(card, config, paragraphDensity = density)!!
                val pixelsPerGap = kotlin.math.ceil(dp * density).toInt()
                assertEquals("kind=$index dp=$dp density=$density",
                    zero.size.height + boundaries[index] * pixelsPerGap, actual.size.height)
                assertEquals(zero.size.width, actual.size.width)
                assertNotNull(prepare(card, config, paragraphDensity = density, maxHeight = actual.size.height))
                assertNull(prepare(card, config, paragraphDensity = density, maxHeight = actual.size.height - 1))
            }
            if (index >= 2) assertTrue("Explicit zero must be more compact than legacy fixed gaps",
                zero.size.height < prepare(card, null)!!.size.height)
        }
    }

    @Test
    fun eachItemOwnsOnlyItsVisibleCrossBlockBoundary() {
        val chapterReview = """{"userName":"读者","text":"短正文","createTime":"今天","agreeAmount":3}"""
        val twoReviews = """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[$chapterReview,$chapterReview]}"""
        val noBoundary = setOf(
            NativeReviewCardTypography.Item.GOD_REVIEW_LABEL,
            NativeReviewCardTypography.Item.GOD_REVIEW_BODY,
            NativeReviewCardTypography.Item.AUTHOR_REVIEW_LABEL,
            NativeReviewCardTypography.Item.AUTHOR_REVIEW_BODY,
            NativeReviewCardTypography.Item.AUTHOR_SAY_FOOTER,
            NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE
        )
        for (item in NativeReviewCardTypography.Item.values()) {
            val index = listOf("godReview", "authorReview", "authorSay", "chapterSay").indexOf(item.kind)
            // Metadata is final in a single review, so give it a following review to expose its after-gap.
            val card = if (item == NativeReviewCardTypography.Item.CHAPTER_SAY_TIME ||
                item == NativeReviewCardTypography.Item.CHAPTER_SAY_LIKES) twoReviews else shortCards[index]
            val original = prepare(card)!!
            for (dp in listOf(2f, 12f)) {
                val config = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = dp))
                val actual = prepare(card, config)!!
                assertEquals(item.jsonKey, original.size.height + if (item in noBoundary) 0 else dp.toInt(),
                    actual.size.height)
                if (item in noBoundary) {
                    val before = original.render()!!
                    val after = actual.render()!!
                    try { assertTrue(item.jsonKey, before.sameAs(after)) }
                    finally { before.recycle(); after.recycle() }
                }
            }
        }
    }

    @Test
    fun invisibleItemsCannotSupplyMixedRowOrAbsentBlockGaps() {
        val fixtures = listOf(
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[],"replyCount":0,"footer":""}""" to listOf(
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_INTRO,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER,
                NativeReviewCardTypography.Item.AUTHOR_SAY_REPLY,
                NativeReviewCardTypography.Item.AUTHOR_SAY_FOOTER),
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[{"name":"","tips":"群说明","number":"","actionUrl":""}],"replyCount":1,"footer":"页尾"}""" to listOf(
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER),
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[{"name":"群名","tips":"","number":"1","actionUrl":""}],"replyCount":1,"footer":"页尾"}""" to listOf(
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS),
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[{"name":"  ","tips":"群说明","number":"1","actionUrl":""}],"replyCount":1,"footer":"页尾"}""" to listOf(
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME),
            """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"正文","groups":[{"name":"","tips":"","number":"","actionUrl":""}],"replyCount":1,"footer":"页尾"}""" to listOf(
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NAME,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_TIPS,
                NativeReviewCardTypography.Item.AUTHOR_SAY_GROUP_NUMBER),
            """{"v":1,"kind":"chapterSay","totalCount":1,"reviews":[{"userName":"读者","text":"正文","createTime":"","agreeAmount":0}]}""" to listOf(
                NativeReviewCardTypography.Item.CHAPTER_SAY_TIME)
        )
        for ((card, items) in fixtures) for (item in items) {
            val original = prepare(card)!!
            val changed = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = 96f))
            val actual = prepare(card, changed)!!
            assertEquals(item.jsonKey, original.size, actual.size)
            val before = original.render()!!
            val after = actual.render()!!
            try { assertTrue(item.jsonKey, before.sameAs(after)) }
            finally { before.recycle(); after.recycle() }
        }
        val review = """{"userName":"读者","text":"正文","createTime":"","agreeAmount":1}"""
        val card = """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[$review,$review]}"""
        val template = NativeReviewCardTemplate.Config(reviewDetailsNoTime = " ${'$'}{agreeAmount}")
        val item = NativeReviewCardTypography.Item.CHAPTER_SAY_TIME
        val changed = defaults.withStyle(item, defaults[item].copy(paragraphSpacingDp = 96f))
        // Keep the literal leading space in both sources: it is content, not an after-gap owner.
        val original = prepare(card, template = template)!!
        val actual = prepare(card, changed, template = template)!!
        assertEquals("Whitespace TIME prefix must not push the following review down", original.size, actual.size)
        val before = original.render()!!
        val after = actual.render()!!
        try { assertTrue("Only the visible LIKES run owns this row's after-gap", before.sameAs(after)) }
        finally { before.recycle(); after.recycle() }
    }

    @Test
    fun templateGapStillControlsHorizontalGeometryAndOnlyLegacyVerticalGaps() {
        val narrow = NativeReviewCardTemplate.Config(gapEm = .1f)
        val wide = narrow.copy(gapEm = 4f)
        for ((index, card) in shortCards.withIndex()) {
            for (dp in listOf(0f, 2f, 12f)) {
                val config = allParagraphSpacing(dp)
                val first = prepare(card, config, template = narrow)!!
                val second = prepare(card, config, template = wide)!!
                assertEquals("gapEm must not add vertical item spacing: $index/$dp", first.size, second.size)
                val before = first.render()!!
                val after = second.render()!!
                try { assertFalse("Horizontal gap/left offsets remain effective: $index/$dp", before.sameAs(after)) }
                finally { before.recycle(); after.recycle() }
            }
            val legacyNarrow = prepare(card, null, template = narrow)!!
            val legacyWide = prepare(card, null, template = wide)!!
            val boundaries = listOf(0, 0, 6, 3)[index]
            assertEquals("Null typography keeps ceil(20 * gapEm) per boundary", legacyNarrow.size.height +
                boundaries * (kotlin.math.ceil(20f * wide.gapEm).toInt() -
                    kotlin.math.ceil(20f * narrow.gapEm).toInt()), legacyWide.size.height)
        }
        val badge = NativeReviewCardTypography.Item.AUTHOR_SAY_RIBBON_BADGE
        val expanded = defaults.withStyle(badge, defaults[badge].copy(sizeSp = 80f))
        val zero = prepare(shortCards[2], expanded, template = narrow)!!
        for (dp in listOf(0f, 2f, 12f)) {
            val config = expanded.withStyle(badge, expanded[badge].copy(paragraphSpacingDp = dp))
            val first = prepare(shortCards[2], config, template = narrow)!!
            val second = prepare(shortCards[2], config, template = wide)!!
            assertEquals("Expanded ribbon safety uses its own item gap", zero.size.height + dp.toInt(), first.size.height)
            assertEquals("Expanded ribbon cannot reintroduce template vertical gaps", first.size, second.size)
        }
    }

    @Test
    fun dividerConsumesOnePixelAndNoAdditionalLegacyGapInExplicitMode() {
        val review = """{"userName":"读者","text":"正文","createTime":"今天","agreeAmount":1}"""
        val card = """{"v":1,"kind":"chapterSay","totalCount":2,"reviews":[$review,$review]}"""
        val template = NativeReviewCardTemplate.Config(gapEm = 4f, showAvatar = false)
        val zero = prepare(card, allParagraphSpacing(0f), template = template)!!
        val noGap = prepare(card, allParagraphSpacing(0f), template = template.copy(gapEm = 0f))!!
        assertEquals(noGap.size, zero.size)
        for (dp in listOf(2f, 12f)) assertEquals(zero.size.height + 6 * dp.toInt(),
            prepare(card, allParagraphSpacing(dp), template = template)!!.size.height)
        // Sum the seven short single-line blocks independently; only the divider contributes 1px.
        val font = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply { textSize = 20f; isFakeBoldText = true }
        val titleHeight = android.text.StaticLayout.Builder.obtain("读者", 0, 2, font, 500)
            .setIncludePad(true).build().height
        font.isFakeBoldText = false
        val bodyHeight = android.text.StaticLayout.Builder.obtain("正文", 0, 2, font, 500)
            .setIncludePad(true).build().height
        font.textSize = 13.6f * 1.25f
        val detailHeight = android.text.StaticLayout.Builder.obtain("今天", 0, 2, font, 500)
            .setIncludePad(true).build().height
        assertEquals(30 + titleHeight * 3 + bodyHeight * 2 + detailHeight * 2 + 1, zero.size.height)
    }

    @Test
    fun zeroTwoAndTwelveDpExportMatchesDirectDrawForEveryKindAndTheme() {
        val directory = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "native-review-card-zero-gap")
        assertTrue(directory.isDirectory || directory.mkdirs())
        val heights = JSONArray()
        for ((index, card) in cards.withIndex()) for (dp in listOf(0f, 2f, 12f)) for (night in listOf(false, true)) {
            val config = allParagraphSpacing(dp)
            val plan = prepare(card, config, night = night)!!
            val zeroHeight = prepare(card, allParagraphSpacing(0f), night = night)!!.size.height
            val gaps = listOf(0, 1, 9, 4)[index]
            assertEquals(zeroHeight + gaps * dp.toInt(), plan.size.height)
            assertNotNull(prepare(card, config, night = night, maxHeight = plan.size.height))
            assertNull(prepare(card, config, night = night, maxHeight = plan.size.height - 1))
            val export = plan.render()!!
            val direct = Bitmap.createBitmap(plan.size.width, plan.size.height, Bitmap.Config.ARGB_8888)
            val kind = listOf("godReview", "authorReview", "authorSay", "chapterSay")[index]
            val filename = "$kind-${if (night) "night" else "day"}-${dp.toInt()}dp.png"
            try {
                assertTrue(plan.drawTo(Canvas(direct), RectF(0f, 0f, direct.width.toFloat(), direct.height.toFloat()), false))
                assertTrue("dp=$dp night=$night", export.sameAs(direct))
                File(directory, filename).outputStream().use { output ->
                    assertTrue(export.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                heights.put(JSONObject().put("file", filename).put("kind", kind).put("night", night)
                    .put("paragraphSpacingDp", dp).put("density", 1f).put("scaledDensity", 1.25f)
                    .put("width", plan.size.width).put("height", plan.size.height)
                    .put("zeroHeight", zeroHeight).put("gapCount", gaps)
                    .put("sourceSha256", card.encodeUtf8().sha256().hex()).put("cacheKey", plan.cacheKey))
            } finally { export.recycle(); direct.recycle() }
        }
        assertEquals(24, heights.length())
        File(directory, "heights.json").writeText(heights.toString(2))
    }

    @Test
    fun invalidDensityFallsBackWithoutChangingTheLegacyDefaultPath() {
        for (density in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertNull(prepare(cards[1], density = density))
            assertNotNull(prepare(cards[1], config = null, density = density))
        }
    }
}
