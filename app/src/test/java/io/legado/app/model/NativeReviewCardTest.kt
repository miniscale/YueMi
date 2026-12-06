package io.legado.app.model

import okio.ByteString.Companion.encodeUtf8
import java.util.Date
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeReviewCardTest {

    @Test
    fun `parsed source retains full style and prioritizes nonblank pclick`() {
        val raw = src("""{"v":1,"kind":"godReview","text":"全文","paragraphId":"12"}""")
            .replace("\"style\":\"FULL\"", "\"style\":\"FULL\",\"pclick\":\"showBrowser(12)\"")
        val parsed = NativeReviewCard.parseSource(raw)!!
        assertEquals(raw, parsed.rawSrc)
        assertTrue(parsed.isFull)
        assertEquals("showBrowser(12)", parsed.click)
        assertEquals(NativeReviewCard.parse(raw), parsed.card)
        assertEquals("https://example.invalid/", NativeReviewCard.parseSource(
            raw.replace("showBrowser(12)", "  "))!!.click)
    }

    @Test
    fun `parse session reuses accepted and rejected results`() {
        var calls = 0
        val session = NativeReviewCard.ParseSession { raw ->
            calls++
            NativeReviewCard.parseSource(raw)
        }
        val raw = src("""{"v":1,"kind":"godReview","text":"全文","paragraphId":"12"}""")
        assertTrue(session.parse(raw) === session.parse(raw))
        assertNull(session.parse("native://review,{}"))
        assertNull(session.parse("native://review,{}"))
        assertEquals(2, calls)
    }


    @Test
    fun `parse session evicts oldest failures at entry and character limits`() {
        var calls = 0
        val session = NativeReviewCard.ParseSession { calls++; null }
        repeat(257) { session.parse("invalid-$it") }
        session.parse("invalid-256")
        assertEquals(257, calls)
        session.parse("invalid-0")
        assertEquals(258, calls)
        val large = "x".repeat(1_100_000)
        session.parse(large)
        session.parse("y" + large)
        session.parse(large)
        assertEquals(261, calls)
    }

    private fun src(json: String): String =
        "data:image/svg+xml;base64,PHN2Zy8+,{\"style\":\"FULL\",\"click\":\"https://example.invalid/\",\"nativeCard\":\"${json.encodeUtf8().base64()}\"}"

    @Test
    fun `native only source carries complete data without SVG`() {
        val legacy = src("""{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"","text":"完整正文😀","groups":[],"replyCount":0,"footer":"页尾"}""")
        val native = legacy.replace("data:image/svg+xml;base64,PHN2Zy8+", "native://review")
        assertTrue(NativeReviewCard.isNativeSource(native))
        assertTrue(NativeReviewCard.hasMetadata(native))
        val card = NativeReviewCard.parse(native)!!
        assertEquals("作者\n完整正文😀\n页尾", NativeReviewCard.fallbackText(card))
        assertFalse(NativeReviewCard.isNativeSource("native://review-unknown,{}"))
        assertNull(NativeReviewCard.parse(native.replace("native://review", "native://other")))
    }

    @Test
    fun `plain text fallback preserves every exported field without truncation`() {
        val text = "完整正文😀\n".repeat(1_000)
        val author = NativeReviewCard.AuthorSay("作者", "https://example.test/avatar", text,
            listOf(NativeReviewCard.Group("群名", "群说明", "12345", "https://example.test/group")),
            9, "页尾")
        assertEquals("作者\n${text}\n群名\n群说明\n12345\nhttps://example.test/group\n9条回复\n页尾",
            NativeReviewCard.fallbackText(author))
        val chapter = NativeReviewCard.ChapterSay(42, listOf(
            NativeReviewCard.ChapterReview("读者", text, "2026-11-28", 7),
        ))
        assertEquals("本章说 42条评论\n读者\n${text}\n2026-11-28\n7赞", NativeReviewCard.fallbackText(chapter))
        assertEquals("神评论\n${text}", NativeReviewCard.fallbackText(NativeReviewCard.Review("godReview", text, "1")))
        assertEquals("作家评论\n${text}", NativeReviewCard.fallbackText(NativeReviewCard.Review("authorReview", text, "2")))
    }

    @Test
    fun `plain SVG stays on old path`() {
        assertFalse(NativeReviewCard.hasMetadata("data:image/svg+xml;base64,PHN2Zy8+"))
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+"))
    }

    @Test
    fun `metadata presence does not imply accepted card`() {
        val raw = "data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":false}"
        assertTrue(NativeReviewCard.hasMetadata(raw))
        assertNull(NativeReviewCard.parse(raw))
        assertTrue(NativeReviewCard.hasMetadata("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":broken}"))
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":broken}"))
    }

    @Test
    fun `full unicode review and paragraph id are preserved`() {
        for (kind in listOf("godReview", "authorReview")) {
            val card = NativeReviewCard.parse(src("""{"v":1,"kind":"$kind","text":"你好😀\n第二行","paragraphId":"12345678901234567890"}"""))
            assertNotNull(card)
            card as NativeReviewCard.Review
            assertEquals("你好😀\n第二行", card.text)
            assertEquals("12345678901234567890", card.paragraphId)
            assertEquals(kind, card.kind)
        }
    }

    @Test
    fun `author say retains groups footer and complete text`() {
        val json = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"https://example.invalid/avatar","text":"完整作者正文😀","groups":[{"name":"书友群","tips":"群附加文案","number":"123456","actionUrl":"https://example.invalid/join"}],"replyCount":12,"footer":"全部回复"}"""
        val card = NativeReviewCard.parse(src(json)) as NativeReviewCard.AuthorSay
        assertEquals("完整作者正文😀", card.text)
        assertEquals("群附加文案", card.groups.single().tips)
        assertEquals("123456", card.groups.single().number)
        assertEquals("全部回复", card.footer)
        assertEquals(12L, card.replyCount)
    }

    @Test
    fun `chapter say preserves avatar urls and reads older cards without avatar fields`() {
        val json = """{"v":1,"kind":"chapterSay","totalCount":9,"reviews":[{"userName":"读者","text":"全文","createTime":"2026-01-01","agreeAmount":3,"avatarUrl":"https://example.invalid/user.png"},{"userName":"旧读者","text":"旧缓存","createTime":"","agreeAmount":0}]}"""
        val card = NativeReviewCard.parse(src(json)) as NativeReviewCard.ChapterSay
        assertEquals(9L, card.totalCount)
        assertEquals("全文", card.reviews[0].text)
        assertEquals("2026-01-01", card.reviews[0].createTime)
        assertEquals(3L, card.reviews[0].agreeAmount)
        assertEquals("https://example.invalid/user.png", card.reviews[0].avatarUrl)
        assertEquals("", card.reviews[1].avatarUrl)
    }

    @Test
    fun `reject unknown versions missing fields wrong types and negative counts`() {
        val invalid = listOf(
            """{"v":2,"kind":"godReview","text":"x","paragraphId":"1"}""",
            """{"v":1,"kind":"unknown","text":"x","paragraphId":"1"}""",
            """{"v":1,"kind":"godReview","text":"x"}""",
            """{"v":1,"kind":"godReview","text":1,"paragraphId":"1"}""",
            """{"v":1,"kind":"godReview","text":"x","paragraphId":1}""",
            """{"v":"1","kind":"godReview","text":"x","paragraphId":"1"}""",
            """{"v":1,"kind":"chapterSay","totalCount":-1,"reviews":[]}""",
            """{"v":1,"kind":"chapterSay","totalCount":1.5,"reviews":[]}""",
            """{"v":1,"kind":"chapterSay","totalCount":"1","reviews":[]}""",
            """{"v":1,"kind":"authorSay","authorName":"x","avatarUrl":"","text":"x","groups":[{}],"replyCount":0,"footer":""}"""
        )
        invalid.forEach { assertNull(it, NativeReviewCard.parse(src(it))) }
    }

    @Test
    fun `malformed base64 JSON UTF8 and duplicate metadata fail closed`() {
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"!!!\"}"))
        assertNull(NativeReviewCard.parse(src("not JSON")))
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"/w==\"}"))
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"e30=\",\"nativeCard\":\"e30=\"}"))
        assertNull(NativeReviewCard.parse(src("""{v:1,kind:'godReview',text:'x',paragraphId:'1'}""")))
    }

    @Test
    fun `escaped metadata names are detected and non SVG sources are not accepted`() {
        val valid = src("""{"v":1,"kind":"godReview","text":"x","paragraphId":"1"}""")
            .replace("nativeCard", "native\\u0043ard")
        assertTrue(NativeReviewCard.hasMetadata(valid))
        assertNotNull(NativeReviewCard.parse(valid))
        val notSvg = valid.replace("data:image/svg+xml;base64,PHN2Zy8+", "https://example.invalid/image")
        assertTrue(NativeReviewCard.hasMetadata(notSvg))
        assertNull(NativeReviewCard.parse(notSvg))
    }

    @Test
    fun `duplicate payload keys nested structures and invalid UTF16 are rejected`() {
        val invalid = listOf(
            """{"v":1,"v":1,"kind":"godReview","text":"x","paragraphId":"1"}""",
            """{"v":1,"kind":"godReview","text":"\uD800","paragraphId":"1"}""",
            """{"v":1,"kind":"godReview","text":"\uDC00","paragraphId":"1"}""",
            """{"v":1,"kind":"godReview","text":"x","paragraphId":"1","extra":${"[".repeat(9)}0${"]".repeat(9)}}""",
            """{"v":1,"kind":"godReview","text":"x","paragraphId":"1","extra":[${List(33) { "0" }.joinToString(",")}]}""",
            """{"v":1,"kind":"godReview","text":"x","paragraphId":"1",${List(65) { "\"extra$it\":0" }.joinToString(",")}}"""
        )
        invalid.forEach { assertNull(it, NativeReviewCard.parse(src(it))) }
        assertNotNull(NativeReviewCard.parse(src("""{"v":1,"kind":"godReview","text":"\uD83D\uDE00","paragraphId":"1"}""")))
    }

    @Test
    fun `integer syntax and long overflow fail closed while long max is preserved`() {
        for (count in listOf("1e0", "1.0", "-0", "9223372036854775808", "1e1000000")) {
            assertNull(count, NativeReviewCard.parse(src("""{"v":1,"kind":"chapterSay","totalCount":$count,"reviews":[]}""")))
        }
        val card = NativeReviewCard.parse(src("""{"v":1,"kind":"chapterSay","totalCount":9223372036854775807,"reviews":[]}""")) as NativeReviewCard.ChapterSay
        assertEquals(Long.MAX_VALUE, card.totalCount)
    }

    @Test
    fun `oversized raw source fails closed and whitespace delimiter is bounded`() {
        val enormous = "data:image/svg+xml;base64," + "A".repeat(2_097_152)
        assertNull(NativeReviewCard.parse(enormous))
        assertTrue(NativeReviewCard.hasMetadata(enormous))
        val raw = src("""{"v":1,"kind":"godReview","text":"x","paragraphId":"1"}""")
        assertNotNull(NativeReviewCard.parse(raw.replace(",{", "," + " ".repeat(1_000) + "{")))
        assertNotNull(NativeReviewCard.parse(src("""{"v":1,"kind":"godReview","text":"${"x".repeat(16_384)}","paragraphId":"1"}""")))
    }

    @Test
    fun `numeric review date is milliseconds without seconds guessing`() {
        val zone = TimeZone.getTimeZone("UTC")
        val now = Date(1_700_000_000_000)
        assertEquals("11月14日 22:13:20", NativeReviewCardRenderer.displayTime("1700000000000", now, zone))
        assertEquals("1970年01月20日 16:13:20", NativeReviewCardRenderer.displayTime("1700000001", now, zone))
        assertEquals("2024-01-01 12:34:56", NativeReviewCardRenderer.displayTime("2024-01-01 12:34:56", now, zone))
        assertEquals("", NativeReviewCardRenderer.displayTime("", now, zone))
    }

    @Test
    fun `actual script fixtures preserve normalized emoji complete text and group fields`() {
        // 脚本协作者提供的实际目标函数输出，并非手工构造的 schema。
        val god = NativeReviewCard.parse(src("""{"v":1,"kind":"godReview","text":"  神评👏🙂<&>\n保留完整正文，不能提前截断。","paragraphId":"42"}""")) as NativeReviewCard.Review
        assertEquals("  神评👏🙂<&>\n保留完整正文，不能提前截断。", god.text)
        val author = NativeReviewCard.parse(src("""{"v":1,"kind":"authorSay","authorName":"作者<&>🙂","avatarUrl":"https://invalid.test/avatar.png","text":"  作者全文😂🙂\n第二段，完整保留。  ","groups":[{"name":"读者群<&>","tips":"欢迎👏","number":"001234","actionUrl":"https://invalid.test/group?x=1&y=2"},{"name":"二群","tips":"","number":"5678","actionUrl":""}],"replyCount":23,"footer":"求月票❤️，谢谢支持"}""")) as NativeReviewCard.AuthorSay
        assertEquals("  作者全文😂🙂\n第二段，完整保留。  ", author.text)
        assertEquals("001234", author.groups.first().number)
        assertEquals("欢迎👏", author.groups.first().tips)
        assertEquals("求月票❤️，谢谢支持", author.footer)
        val chapter = NativeReviewCard.parse(src("""{"v":1,"kind":"chapterSay","totalCount":12345,"reviews":[{"userName":"甲🙂","text":"  第一条👏\n完整  ","createTime":"1700000000000","agreeAmount":0},{"userName":"乙","text":"第二条","createTime":"2024-01-01 12:34:56","agreeAmount":12},{"userName":"丙","text":"第三条😂","createTime":"1700000001","agreeAmount":99}]}""")) as NativeReviewCard.ChapterSay
        assertEquals(3, chapter.reviews.size)
        assertEquals("  第一条👏\n完整  ", chapter.reviews.first().text)
        assertEquals("1700000001", chapter.reviews.last().createTime)
    }

    @Test
    fun `bounded strings encoded payload and list prevent untrusted allocations`() {
        assertNull(NativeReviewCard.parse(src("""{"v":1,"kind":"godReview","text":"${"x".repeat(16_385)}","paragraphId":"1"}""")))
        assertNull(NativeReviewCard.parse("data:image/svg+xml;base64,PHN2Zy8+,{\"nativeCard\":\"${"A".repeat(131_073)}\"}"))
        val review = """{"userName":"x","text":"x","createTime":"","agreeAmount":0}"""
        assertNull(NativeReviewCard.parse(src("""{"v":1,"kind":"chapterSay","totalCount":4,"reviews":[${List(4) { review }.joinToString(",")}]}""")))
    }
}
