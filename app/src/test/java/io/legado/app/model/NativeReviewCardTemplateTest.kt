package io.legado.app.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeReviewCardTemplateTest {
    private val dollar = '$'

    @Test
    fun `null and blank select the unchanged default template`() {
        val expected = NativeReviewCardTemplate.Config()
        for (raw in listOf(null, "", " \t\r\n", " ".repeat(32_769))) {
            assertEquals(expected, NativeReviewCardTemplate.parse(raw))
        }
        assertEquals(0.75f, expected.paddingEm, 0f)
        assertEquals(0.55f, expected.gapEm, 0f)
        assertEquals(0.5f, expected.cornerRadiusEm, 0f)
        assertEquals(1f, expected.bodyTextScale, 0f)
        assertEquals(1f, expected.titleTextScale, 0f)
        assertEquals(0.85f, expected.detailTextScale, 0f)
        assertEquals(true, expected.showAvatar)
        assertEquals("神评", expected.godReviewTitle)
        assertEquals("作家评论", expected.authorReviewTitle)
        assertEquals("${dollar}{authorName}", expected.authorSayTitle)
        assertEquals("本章说", expected.chapterSayTitle)
        assertEquals("查看${dollar}{replyCount}条回复 >", expected.replyCount)
        assertEquals("${dollar}{number}, 申请加群", expected.groupNumber)
        assertEquals("${dollar}{time} · 赞 ${dollar}{agreeAmount}", expected.reviewDetails)
        assertEquals("赞 ${dollar}{agreeAmount}", expected.reviewDetailsNoTime)
    }

    @Test
    fun `default JSON is editable versioned and round trips without configuration access`() {
        val raw = NativeReviewCardTemplate.defaultJson()
        assertEquals(NativeReviewCardTemplate.Config(), NativeReviewCardTemplate.parse(raw))
        assertEquals(raw, NativeReviewCardTemplate.Config().toJson())
        assertEquals(NativeReviewCardTemplate.Config(), NativeReviewCardTemplate.parse("""{"v":1}"""))
    }

    @Test
    fun `valid custom template preserves exact labels and proportional dimensions`() {
        val raw = """{
            "v":1,"paddingEm":1.25,"gapEm":0.25,"cornerRadiusEm":0,
            "bodyTextScale":1.5,"titleTextScale":1.2,"detailTextScale":0.75,
            "showAvatar":false,"godReviewTitle":"精选😀","authorReviewTitle":"作者评论",
            "authorSayTitle":"${dollar}{authorName} 的话","chapterSayTitle":"讨论 ${dollar}{totalCount}",
            "replyCount":"回复(${dollar}{replyCount})","groupNumber":"QQ ${dollar}{number}",
            "reviewDetails":"${dollar}{agreeAmount} 赞 / ${dollar}{time}","reviewDetailsNoTime":"${dollar}{agreeAmount} 赞"
        }"""
        val config = NativeReviewCardTemplate.parse(raw)!!
        assertEquals(1.25f, config.paddingEm, 0f)
        assertEquals(0.25f, config.gapEm, 0f)
        assertEquals(0f, config.cornerRadiusEm, 0f)
        assertEquals(1.5f, config.bodyTextScale, 0f)
        assertEquals(1.2f, config.titleTextScale, 0f)
        assertEquals(0.75f, config.detailTextScale, 0f)
        assertEquals(false, config.showAvatar)
        assertEquals("精选😀", config.godReviewTitle)
        assertEquals("作者 的话", NativeReviewCardTemplate.format(config.authorSayTitle, mapOf("authorName" to "作者")))
        assertEquals("讨论 42", NativeReviewCardTemplate.format(config.chapterSayTitle, mapOf("totalCount" to "42")))
        assertEquals("回复(3)", NativeReviewCardTemplate.format(config.replyCount, mapOf("replyCount" to "3")))
        assertEquals("QQ 00123", NativeReviewCardTemplate.format(config.groupNumber, mapOf("number" to "00123")))
        assertEquals("9 赞 / 今天", NativeReviewCardTemplate.format(config.reviewDetails, mapOf("agreeAmount" to "9", "time" to "今天")))
        assertEquals(config, NativeReviewCardTemplate.parse(config.toJson()))
    }

    @Test
    fun `placeholder values are inserted once without recursive substitution or replacement syntax`() {
        val config = NativeReviewCardTemplate.parse(
            """{"v":1,"reviewDetails":"${dollar}{time}/${dollar}{agreeAmount}/${dollar}{time}"}"""
        )!!
        val time = "${dollar}{agreeAmount} ${dollar}1 \\ 😀"
        assertEquals(
            "$time/7/$time",
            NativeReviewCardTemplate.format(config.reviewDetails, mapOf("time" to time, "agreeAmount" to "7"))
        )
        val author = NativeReviewCardTemplate.Config()
        assertEquals(
            "${dollar}{authorName}",
            NativeReviewCardTemplate.format(author.authorSayTitle, mapOf("authorName" to "${dollar}{authorName}"))
        )
    }

    @Test
    fun `labels without placeholders and empty labels are valid`() {
        val config = NativeReviewCardTemplate.parse("""{"v":1,"authorSayTitle":"固定标题","reviewDetails":"","replyCount":"回复"}""")!!
        assertEquals("固定标题", NativeReviewCardTemplate.format(config.authorSayTitle, emptyMap()))
        assertEquals("", NativeReviewCardTemplate.format(config.reviewDetails, emptyMap()))
        assertEquals("回复", config.replyCount)
    }

    @Test
    fun `numeric boundaries are inclusive and omitted fields keep defaults`() {
        for (field in listOf("paddingEm", "gapEm", "cornerRadiusEm")) {
            for (value in listOf("0", "4", "4.0", "4e0")) {
                assertNotNull("$field=$value", NativeReviewCardTemplate.parse("""{"v":1,"$field":$value}"""))
            }
        }
        for (field in listOf("bodyTextScale", "titleTextScale", "detailTextScale")) {
            for (value in listOf("0.5", "2", "2e0")) {
                assertNotNull("$field=$value", NativeReviewCardTemplate.parse("""{"v":1,"$field":$value}"""))
            }
        }
        val config = NativeReviewCardTemplate.parse("""{"v":1,"showAvatar":false}""")!!
        assertEquals(NativeReviewCardTemplate.Config().copy(showAvatar = false), config)
    }

    @Test
    fun `out of range values reject before floating point rounding or overflow`() {
        for (field in listOf("paddingEm", "gapEm", "cornerRadiusEm")) {
            for (value in listOf("-0.01", "-1e-999", "4.00000000000000000001", "1e999", "1e999999999999")) {
                val raw = """{"v":1,"$field":$value}"""
                assertNull(raw, NativeReviewCardTemplate.parse(raw))
            }
        }
        for (field in listOf("bodyTextScale", "titleTextScale", "detailTextScale")) {
            for (value in listOf("0", "0.49999999999999999999", "2.00000000000000000001", "1e-999", "1e999")) {
                val raw = """{"v":1,"$field":$value}"""
                assertNull(raw, NativeReviewCardTemplate.parse(raw))
            }
        }
    }

    @Test
    fun `version is required and must be the exact supported integer`() {
        for (raw in listOf("{}", """{"v":0}""", """{"v":2}""", """{"v":"1"}""", """{"v":1.0}""", """{"v":1e0}""", """{"v":true}""", """{"v":null}""")) {
            assertNull(raw, NativeReviewCardTemplate.parse(raw))
        }
    }

    @Test
    fun `types unknown fields duplicate names and malformed JSON reject strictly`() {
        val invalid = listOf(
            "null", "[]", "1", "true", "not JSON", "{v:1}", "{'v':1}", """{"v":1,}""",
            """{"v":1} {}""", """{"v":1} // comment""", """{"v":1,"v":1}""",
            """{"v":1,"paddingEm":1,"padding\u0045m":2}""",
            """{"v":1,"paddingEm":"1"}""", """{"v":1,"gapEm":false}""",
            """{"v":1,"showAvatar":"false"}""", """{"v":1,"showAvatar":0}""",
            """{"v":1,"godReviewTitle":7}""", """{"v":1,"replyCount":null}""",
            """{"v":1,"bodyTextScale":NaN}""", """{"v":1,"bodyTextScale":Infinity}""",
            """{"v":1,"unknown":1}""", """{"v":1,"layout":{"paddingEm":1}}""",
            """{"v":1,"gapEm":[1]}""", """{"v":1,"showAvatar":{}}"""
        )
        invalid.forEach { assertNull(it, NativeReviewCardTemplate.parse(it)) }
    }

    @Test
    fun `only field specific complete placeholders are allowed`() {
        val invalid = listOf(
            """{"v":1,"godReviewTitle":"${dollar}{text}"}""",
            """{"v":1,"authorReviewTitle":"${dollar}{authorName}"}""",
            """{"v":1,"authorSayTitle":"${dollar}{totalCount}"}""",
            """{"v":1,"chapterSayTitle":"${dollar}{authorName}"}""",
            """{"v":1,"replyCount":"${dollar}{number}"}""",
            """{"v":1,"groupNumber":"${dollar}{replyCount}"}""",
            """{"v":1,"reviewDetailsNoTime":"${dollar}{time}"}""",
            """{"v":1,"authorSayTitle":"${dollar}{authorName"}""",
            """{"v":1,"authorSayTitle":"${dollar}{}"}""",
            """{"v":1,"authorSayTitle":"${dollar}{ authorName }"}""",
            """{"v":1,"authorSayTitle":"${dollar}{${dollar}{authorName}}"}"""
        )
        invalid.forEach { assertNull(it, NativeReviewCardTemplate.parse(it)) }
    }

    @Test
    fun `raw size template length and Unicode are bounded without truncation`() {
        assertNotNull(NativeReviewCardTemplate.parse("""{"v":1,"godReviewTitle":"${"x".repeat(512)}"}"""))
        assertNull(NativeReviewCardTemplate.parse("""{"v":1,"godReviewTitle":"${"x".repeat(513)}"}"""))
        assertNull(NativeReviewCardTemplate.parse("""{"v":1}""" + " ".repeat(32_768)))
        assertNull(NativeReviewCardTemplate.parse("""{"v":1,"godReviewTitle":"\uD800"}"""))
        assertNull(NativeReviewCardTemplate.parse("""{"v":1,"godReviewTitle":"\uDC00"}"""))
        assertNotNull(NativeReviewCardTemplate.parse("""{"v":1,"godReviewTitle":"\uD83D\uDE00"}"""))
        assertNull(NativeReviewCardTemplate.parse("""{"v":1,"unknown":${"[".repeat(1_000)}0${"]".repeat(1_000)}}"""))
    }

    @Test
    fun `direct configuration construction obeys the same validation`() {
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(paddingEm = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(gapEm = Float.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(cornerRadiusEm = -1f) }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(bodyTextScale = 0f) }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(authorSayTitle = "${dollar}{text}") }
        assertThrows(IllegalArgumentException::class.java) { NativeReviewCardTemplate.Config(godReviewTitle = "\uD800") }
    }

    @Test
    fun `all valid labels can round trip even at the worst JSON escape expansion`() {
        val label = "\u0000".repeat(512)
        val config = NativeReviewCardTemplate.Config(
            godReviewTitle = label, authorReviewTitle = label, authorSayTitle = label,
            chapterSayTitle = label, replyCount = label, groupNumber = label,
            reviewDetails = label, reviewDetailsNoTime = label
        )
        assertEquals(config, NativeReviewCardTemplate.parse(config.toJson()))
    }

    @Test
    fun `nullable overrides and empty theme colors retain legacy defaults`() {
        val config = NativeReviewCardTemplate.parse("""{"v":1,"showAuthorAvatar":null,"showChapterAvatar":null,"textColors":{"authorSay.body":{}},"divider":{"color":{}}}""")!!
        assertEquals(true, config.avatarVisibleFor("authorSay"))
        assertEquals(config, NativeReviewCardTemplate.parse(config.toJson()))
        assertEquals(0xFF112233.toInt(), NativeReviewCardTemplate.ThemeColor(day = "#112233").resolve(false, 0))
        assertEquals(0x80112233.toInt(), NativeReviewCardTemplate.ThemeColor(night = "#80112233").resolve(true, 0))
        assertEquals(42, NativeReviewCardTemplate.ThemeColor(day = "#112233").resolve(true, 42))
    }

    @Test
    fun `new style fields round trip and preserve legacy avatar fallback`() {
        val legacy = NativeReviewCardTemplate.parse("""{"v":1,"showAvatar":false}""")!!
        assertEquals(false, legacy.avatarVisibleFor("authorSay"))
        assertEquals(false, legacy.avatarVisibleFor("chapterSay"))

        val custom = NativeReviewCardTemplate.parse("""{
            "v":1,
            "showAvatar":false,
            "showAuthorAvatar":true,
            "textColors":{"authorSay.groupName":{"day":"#112233","night":"#AABBCCDD"}},
            "cardBackground":{"chapterSay":{"day":"#010203"}},
            "divider":{"lengthRatio":0.75,"thicknessDp":2,"verticalSpacingDp":4,"color":{"night":"#334455"}}
        }""")!!
        assertEquals(true, custom.avatarVisibleFor("authorSay"))
        assertEquals(false, custom.avatarVisibleFor("chapterSay"))
        assertEquals("#112233", custom.textColors.getValue("authorSay.groupName").day)
        assertEquals("#AABBCCDD", custom.textColors.getValue("authorSay.groupName").night)
        assertEquals("#010203", custom.cardBackground.getValue("chapterSay").day)
        assertEquals(0.75f, custom.divider.lengthRatio!!, 0f)
        assertEquals(2f, custom.divider.thicknessDp!!, 0f)
        assertEquals(4f, custom.divider.verticalSpacingDp!!, 0f)
        assertEquals("#334455", custom.divider.color.night)
        assertEquals(custom, NativeReviewCardTemplate.parse(custom.toJson()))
    }

    @Test
    fun `new style fields reject unknown names invalid colors and out of range dimensions`() {
        val invalid = listOf(
            """{"v":1,"showAuthorAvatar":"yes"}""",
            """{"v":1,"showChapterAvatar":1}""",
            """{"v":1,"textColors":{"unknown.body":{"day":"#112233"}}}""",
            """{"v":1,"textColors":{"authorSay.body":{"day":"red"}}}""",
            """{"v":1,"cardBackground":{"unknown":{"day":"#112233"}}}""",
            """{"v":1,"divider":{"lengthRatio":1.01}}""",
            """{"v":1,"divider":{"thicknessDp":16.01}}""",
            """{"v":1,"divider":{"verticalSpacingDp":-0.01}}""",
            """{"v":1,"divider":{"unknown":1}}""",
            """{"v":1,"textColors":{"authorSay.body":{"day":"#112233","day":"#445566"}}}"""
        )
        invalid.forEach { assertNull(it, NativeReviewCardTemplate.parse(it)) }
    }

    @Test
    fun `complete canonical JSON distinguishes even fields unused by a card`() {
        val original = NativeReviewCardTemplate.Config()
        val changed = original.copy(chapterSayTitle = "另一个标题")
        assertNotEquals(original.toJson(), changed.toJson())
        assertEquals(changed, NativeReviewCardTemplate.parse(changed.toJson()))
    }
}
