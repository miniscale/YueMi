package io.legado.app.model

import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphBubbleTemplateTest {

    @Test
    fun `explicit badge aliases win and audio metadata supplies a note`() {
        assertEquals("语音", ParagraphBubbleTemplate.badgeText(mapOf("badgeText" to "语音", "hasAudio" to "true")))
        assertEquals("播", ParagraphBubbleTemplate.badgeText(mapOf("badge" to "播", "audioCount" to "3")))
        assertEquals("♪", ParagraphBubbleTemplate.badgeText(mapOf("hasAudio" to "true")))
        assertEquals("♪", ParagraphBubbleTemplate.badgeText(mapOf("hasAudio" to "1")))
        assertEquals("♪", ParagraphBubbleTemplate.badgeText(mapOf("audioCount" to "2")))
        assertEquals("manual", ParagraphBubbleTemplate.badgeText(mapOf("badge" to "manual"), legacyAudioSvg()))
        assertEquals("", ParagraphBubbleTemplate.badgeText(emptyMap()))
    }

    @Test
    fun `legacy audio svg is recognized conservatively`() {
        assertEquals("♪", ParagraphBubbleTemplate.badgeText(emptyMap(), legacyAudioSvg()))
        assertEquals("", ParagraphBubbleTemplate.badgeText(emptyMap(), "<svg viewBox='0 0 1024 1024'><circle cx='800' cy='200' r='150'/></svg>"))
        assertEquals("", ParagraphBubbleTemplate.badgeText(emptyMap(), "<svg viewBox='0 0 1024 1024'><circle cx='10' cy='10' r='4'/><svg><path d='M0 0'/></svg></svg>"))
        val unrelatedNestedPath = """<svg viewBox="0 0 1024 1024"><circle cx="800" cy="200" r="150"/><svg x="717.5" y="117.5" width="165" height="165" viewBox="0 0 1024 1024"><path d="M0 0"/></svg></svg>"""
        assertEquals("", ParagraphBubbleTemplate.badgeText(emptyMap(), unrelatedNestedPath))
    }

    @Test
    fun `badge color alias is nullable`() {
        assertEquals("#aabbcc", ParagraphBubbleTemplate.badgeColor(mapOf("badgeColor" to "#aabbcc")))
        assertEquals("red", ParagraphBubbleTemplate.badgeColor(mapOf("badgecolor" to "red")))
        assertNull(ParagraphBubbleTemplate.badgeColor(emptyMap()))
    }

    @Test
    fun `template placeholders are replaced case insensitively in one pass and escaped`() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg"><text>${'$'}{displayText}/${'$'}NUM/{{displayColor}}/${'$'}color/${'$'}{badge}/${'$'}{BADGETEXT}/${'$'}{badgeColor}</text></svg>"""
        val insertedText = "<& ${'$'}{color} &"
        val result = ParagraphBubbleTemplate.render(template, insertedText, "#123456", "A&B<", "#abcdef")
        val doc = Jsoup.parse(result, "", Parser.xmlParser())
        assertEquals("$insertedText/$insertedText/#123456/#123456/A&B</A&B</#abcdef", doc.selectFirst("text")?.text())
        assertTrue(result.contains("&lt;&amp;"))
        assertTrue(result.contains("A&amp;B&lt;"))
        assertTrue(result.contains("#abcdef"))
    }

    @Test
    fun `audio badge uses reference ring and waveform with transparent isolation`() {
        val template = """<svg viewBox="10 20 200 100"><g transform="rotate(12)"><path d="bubble"/></g></svg>"""
        val result = ParagraphBubbleTemplate.render(template, "5", "#333333", "♪", "#ff0000")
        val doc = Jsoup.parse(result, "", Parser.xmlParser())
        val ring = doc.selectFirst("svg[data-audio-badge] circle")
        assertEquals("none", ring?.attr("fill"))
        assertEquals("#ff0000", ring?.attr("stroke"))
        assertEquals("30", ring?.attr("stroke-width"))
        assertTrue(doc.select("svg[data-audio-badge] path").any { it.attr("d").startsWith("M122.709333 626.432") })
        assertEquals("189.8828125", doc.selectFirst("mask circle")?.attr("cx"))
        assertEquals("40.1171875", doc.selectFirst("mask circle")?.attr("cy"))
        assertEquals("rotate(12)", doc.selectFirst("g[mask] > g")?.attr("transform"))
    }

    @Test
    fun `audio template substitutes color and falls back when absent or invalid`() {
        val bubble = """<svg viewBox="0 0 64 64"><path d="bubble"/></svg>"""
        val custom = """<svg viewBox="-5 -5 10 10"><path id="custom" fill="${'$'}{badgeColor}" d="M0 0L1 1"/></svg>"""
        val result = ParagraphBubbleTemplate.render(bubble, "5", "gray", "♪", "red", audioBadgeSvgTemplate = custom)
        val doc = Jsoup.parse(result, "", Parser.xmlParser())
        assertEquals("red", doc.selectFirst("#custom")?.attr("fill"))
        assertEquals("-5 -5 10 10", doc.selectFirst("svg[data-audio-badge]")?.attr("viewBox"))
        for (invalid in listOf(null, "", "<html>bad</html>", "<svg/>")) {
            val fallback = ParagraphBubbleTemplate.render(bubble, "5", "gray", "♪", audioBadgeSvgTemplate = invalid)
            assertTrue(Jsoup.parse(fallback, "", Parser.xmlParser()).select("path").any { it.attr("d").startsWith("M122.709333") })
        }
    }

    @Test
    fun `old template gets an overlay badge at coordinates derived from viewbox`() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="10 20 200 100"><circle cx="50" cy="50" r="20"/></svg>"""
        val result = ParagraphBubbleTemplate.render(template, "5", "#333333", "播", "#ff0000")
        val doc = Jsoup.parse(result, "", Parser.xmlParser())
        val badgeCircle = doc.select("svg > circle").last()
        val badgeText = doc.selectFirst("svg > text")
        assertNotNull(badgeCircle)
        assertNotNull(badgeText)
        assertEquals("170.0", badgeCircle?.attr("cx"))
        assertEquals("40.0", badgeCircle?.attr("cy"))
        assertEquals("#ff0000", badgeCircle?.attr("fill"))
        assertEquals("white", badgeText?.attr("fill"))
        assertEquals("播", badgeText?.text())
    }

    @Test
    fun `explicit badge placeholders suppress automatic overlay and empty badge preserves old look`() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg"><text>${'$'}{badgeText}</text></svg>"""
        val explicit = ParagraphBubbleTemplate.render(template, "5", "blue", "♪", "red")
        assertEquals("♪", Jsoup.parse(explicit, "", Parser.xmlParser()).selectFirst("text")?.text())
        assertFalse(explicit.contains("<circle"))

        val oldTemplate = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 50"><text>${'$'}{num}</text></svg>"""
        val withoutBadge = ParagraphBubbleTemplate.render(oldTemplate, "5", "blue")
        assertEquals("5", Jsoup.parse(withoutBadge, "", Parser.xmlParser()).selectFirst("text")?.text())
        assertFalse(withoutBadge.contains("<circle"))
    }

    @Test
    fun `namespaced SVG template keeps its namespace prefix on the overlay`() {
        val template = """<s:svg xmlns:s="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><s:text x="16" y="32">${'$'}{num}</s:text></s:svg>"""
        val result = ParagraphBubbleTemplate.render(template, "12", "#123456", "播")
        val doc = Jsoup.parse(result, "", Parser.xmlParser())
        assertEquals("s:svg", doc.children().first()?.tagName())
        val children = doc.children().first()?.children().orEmpty()
        assertEquals(listOf("s:text", "s:circle", "s:text"), children.map { it.tagName() })
        assertEquals("播", children.last().text())
    }

    @Test
    fun `overlay falls back to width height then sixty four`() {
        val sized = """<svg xmlns="http://www.w3.org/2000/svg" width="120" height="80"></svg>"""
        val sizedDoc = Jsoup.parse(ParagraphBubbleTemplate.render(sized, "", "blue", "x"), "", Parser.xmlParser())
        assertEquals("96.0", sizedDoc.selectFirst("circle")?.attr("cx"))
        assertEquals("16.0", sizedDoc.selectFirst("circle")?.attr("cy"))

        val unsizedDoc = Jsoup.parse(ParagraphBubbleTemplate.render("<svg xmlns='http://www.w3.org/2000/svg'></svg>", "", "blue", "x"), "", Parser.xmlParser())
        assertEquals("51.2", unsizedDoc.selectFirst("circle")?.attr("cx"))
        assertEquals("12.8", unsizedDoc.selectFirst("circle")?.attr("cy"))
    }

    @Test
    fun `type badges use reference SVG paths and mask the top right of the viewbox`() {
        val template = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="10 20 200 100"><g><path d="bubble"/></g></svg>"""
        val checkSvg = ParagraphBubbleTemplate.render(
            template, "5", "#333333", badgeColor = "#ff0000", badgeType = 1,
        )
        val checkDoc = Jsoup.parse(checkSvg, "", Parser.xmlParser())
        val checkRoot = checkDoc.children().first()
        val checkPath = checkRoot?.children()?.firstOrNull { it.tagName() == "path" }
        val mask = checkRoot?.selectFirst("defs mask#paragraphBadgeMask")

        assertTrue(checkPath?.attr("d")?.startsWith("m870.3361,1.8085") == true)
        assertEquals("#ff0000", checkPath?.attr("fill"))
        assertEquals("url(#paragraphBadgeMask)", checkRoot?.selectFirst("g")?.attr("mask"))
        assertEquals("195.3515625", mask?.selectFirst("circle")?.attr("cx"))
        assertEquals("34.6484375", mask?.selectFirst("circle")?.attr("cy"))

        val userSvg = ParagraphBubbleTemplate.render(
            template, "5", "#333333", badgeColor = "#00ff00", badgeType = 2,
        )
        val userPath = Jsoup.parse(userSvg, "", Parser.xmlParser())
            .children().first()?.children()?.firstOrNull { it.tagName() == "path" }
        assertTrue(userPath?.attr("d")?.startsWith("m870.1667,1.61252") == true)
        assertEquals("#00ff00", userPath?.attr("fill"))
    }

    @Test
    fun `closing braces remain outside supported placeholder tokens`() {
        val template = """<svg><text>${'$'}{displayText}|{{badgeText}}|${'$'}color</text></svg>"""
        val result = ParagraphBubbleTemplate.render(template, "12", "red", "♪")
        val document = Jsoup.parse(result, "", Parser.xmlParser())

        assertEquals("12|♪|red", document.selectFirst("text")?.text())
    }

    @Test
    fun `audio template accepts absolute dimensions without viewBox`() {
        val result = ParagraphBubbleTemplate.render(
            """<svg viewBox="0 0 64 64"><text>${'$'}{num}</text></svg>""",
            "12", "#333333", "♪",
            audioBadgeSvgTemplate = """<svg width="32px" height="16px"><path id="custom" d="M0 0h32v16z"/></svg>""",
        )
        val badge = Jsoup.parse(result, "", Parser.xmlParser()).selectFirst("svg[data-audio-badge]")
        assertEquals("0 0 32.0 16.0", badge?.attr("viewBox"))
        assertTrue(badge?.selectFirst("#custom") != null)
    }

    @Test
    fun `audio badge is legible at inline size and stays inside any viewbox`() {
        for (viewBox in listOf("0 0 1024 1024", "10 20 200 100", "-10 -20 100 200")) {
            val bounds = viewBox.split(" ").map(String::toDouble)
            val result = ParagraphBubbleTemplate.render(
                """<svg viewBox="$viewBox"><text x="510" y="650">13</text></svg>""",
                "13", "gray", "♪",
            )
            val doc = Jsoup.parse(result, "", Parser.xmlParser())
            val badge = doc.selectFirst("svg[data-audio-badge]")!!
            val side = minOf(bounds[2], bounds[3])
            val width = badge.attr("width").toDouble()
            val x = badge.attr("x").toDouble()
            val y = badge.attr("y").toDouble()
            assertEquals(side * 380 / 1024, width, 0.00001)
            assertTrue(x >= bounds[0] && y >= bounds[1])
            assertTrue(x + width <= bounds[0] + bounds[2])
            assertTrue(y + width <= bounds[1] + bounds[3])
            val waveform = badge.children().first { it.tagName() == "svg" }
            assertEquals("210", waveform.attr("width"))
            assertEquals("60", waveform.attr("x"))
            assertEquals("13", doc.selectFirst("text")?.text())
        }
    }

    @Test
    fun `web export keeps Android baseline for the known legacy circle template`() {
        val template = legacyCircleTemplate()
        val android = ParagraphBubbleTemplate.render(template, "13", "gray")
        val web = ParagraphBubbleTemplate.renderForWeb(template, "13", "gray", "♪")
        assertEquals("middle", Jsoup.parse(android, "", Parser.xmlParser()).selectFirst("text")?.attr("dominant-baseline"))
        val doc = Jsoup.parse(web, "", Parser.xmlParser())
        assertEquals("650", doc.selectFirst("text")?.attr("y"))
        assertFalse(doc.selectFirst("text")!!.hasAttr("dominant-baseline"))
        assertTrue(doc.selectFirst("svg[data-audio-badge]") != null)
    }

    @Test
    fun `web export preserves arbitrary custom centered and offset text layouts`() {
        for (template in listOf(
            """<svg viewBox="0 0 64 64"><text x="32" y="32" dy=".35em">{{num}}</text></svg>""",
            """<svg viewBox="0 0 1024 1024"><text x="510" y="650" dominant-baseline="middle" font-size="425">{{num}}</text></svg>""",
            """<svg viewBox="0 0 100 100"><text y="50" dominant-baseline="central">{{num}}</text></svg>"""
        )) {
            assertEquals(ParagraphBubbleTemplate.render(template, "13", "gray"),
                ParagraphBubbleTemplate.renderForWeb(template, "13", "gray"))
        }
    }

    @Test
    fun `web compatibility skips legacy circle with explicit custom positioning`() {
        for (attribute in listOf("dy=\"2em\"", "transform=\"translate(0 20)\"", "style=\"dominant-baseline:central\"")) {
            val template = legacyCircleTemplate().replace("<text ", "<text $attribute ")
            assertEquals(ParagraphBubbleTemplate.render(template, "13", "gray"),
                ParagraphBubbleTemplate.renderForWeb(template, "13", "gray"))
        }
    }

    private fun legacyCircleTemplate(): String = """<svg viewBox="0 0 1024 1024" xmlns="http://www.w3.org/2000/svg" width="200" height="200"><path d="M475.9552 42.00448A473.55904 473.55904 0 0 0 41.55392 475.40224a466.51392 466.51392 0 0 0 43.8272 237.01504 114.05312 114.05312 0 0 1 7.45472 79.9744l-34.816 123.78112C45.9776 948.69504 61.44 983.04 99.06176 983.04h401.69472c256.47104 0 474.19392-200.21248 482.03776-456.45824A471.38816 471.38816 0 0 0 475.9552 42.00448zM904.37632 518.144c-3.3792 216.1664-187.12576 386.39616-403.456 386.39616H147.1488l24.10496-88.61696a181.47328 181.47328 0 0 0-11.18208-129.024 390.26688 390.26688 0 0 1-39.91552-208.896 392.86784 392.86784 0 0 1 784.22016 40.1408z" fill="{{color}}"/><text x="510" y="650" font-family="Arial, sans-serif" text-anchor="middle" dominant-baseline="middle" font-size="425" fill="#ff0000" stroke="null">{{num}}</text></svg>"""

    private fun legacyAudioSvg(): String = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024">
        <path d="bubble" fill="#123456"/>
        <circle cx="800" cy="200" r="150" fill="none" stroke="#123456" stroke-width="30"/>
        <svg x="717.5" y="117.5" width="165" height="165" viewBox="0 0 1024 1024"><path d="M122.709333 626.432c0 27.050667-24.96 48.512S11.562667 653.312" fill="#123456"/></svg>
    </svg>"""
}
