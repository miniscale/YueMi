package io.legado.app.model

import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class WebSvgImageTest {
    @Test fun titleImageIsRestoredBeforeSvgAndBubbleConversion() {
        val image = """dp:80,{"click":"showBrowser(-1)","style":"text"}"""
        val content = "完本活动\n　　正文"
        val restored = WebSvgImage.withTitleImage(content, image)
        assertEquals("完本活动<img src=\"$image\">\n　　正文", restored)
        val converted = WebSvgImage.transformContent(restored, 1.25f) { fail(); null }
        assertTrue(converted.substringBefore('\n').contains("data-web-bubble-scale=\"1.25\""))
        assertTrue(converted.contains("showBrowser(-1)"))
        assertEquals("　　正文", converted.substringAfter('\n'))
        assertEquals(content, WebSvgImage.withTitleImage(content, null))
        assertEquals(content, WebSvgImage.withTitleImage(content, " "))
        assertEquals("标题<img src=\"$image\">", WebSvgImage.withTitleImage("标题", image))
    }

    @Test fun embedsAvatarAndKeepsLongVector() {
        val svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"480\" height=\"300\"><image href=\"https://example.com/a.png\"/>" +
            "<path d=\"M0 0h1\"/>".repeat(3000) + "</svg>"
        var calls = 0
        val result = WebSvgImage.selfContained(svg) { calls++; "data:image/png;base64,AQID" }
        assertEquals(1, calls)
        assertTrue(result.contains("data:image/png;base64,AQID"))
        assertFalse(result.contains("https://"))
        assertEquals(3000, Regex("<path").findAll(result).count())
        assertTrue(result.length > 50000)
    }
    @Test fun removesActiveAndExternalReferences() {
        val result = WebSvgImage.selfContained("<svg><script>bad()</script><image href='file:///x'/><use href='https://x'/><rect onclick='x()' fill='url(https://x)'/><style>@import 'https://x';</style></svg>") { fail(); null }
        assertFalse(result.contains("script"))
        assertFalse(result.contains("file:"))
        assertFalse(result.contains("https:"))
        assertFalse(result.contains("onclick"))
    }
    @Test fun preservesLinkedAvatarAndSafePresentation() {
        val result = WebSvgImage.selfContained("""<svg width="480" height="300" viewBox="0 0 480 300"><defs><filter id="shadow"><feDropShadow stdDeviation="2" flood-color="#aaa"/></filter></defs><a href="https://example.com"><image href="https://example.com/a"/><text style="fill:#123456;font-size:20px" filter="url(#shadow)">作者</text></a></svg>""") { "data:image/png;base64,AQID" }
        assertTrue(result.contains("data:image/png;base64,AQID"))
        assertTrue(result.contains("filter=\"url(#shadow)\""))
        assertTrue(result.contains("stdDeviation=\"2\""))
        assertTrue(result.contains("fill=\"#123456\""))
        assertFalse(result.contains("<a "))
    }
    @Test fun transformsLongChapterSourceWithoutChangingRawOptions() {
        val svg = "<svg width='480' height='300'><path d='M0 0h1'/>" + "<path d='M1 1v1'/>".repeat(3000) + "<image href='https://example.com/a'/></svg>"
        val src = "data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg.toByteArray())
        val options = ",{" + "\"pclick\":\"inert()\",\"paragraphId\":\"7\"}"
        val raw = "标题\n段落<img src=\"dp:12,{\"num\":\"12\"}\">\n<img src=\"$src$options\">尾部"
        val result = WebSvgImage.transformContent(raw, 1.25f) { "data:image/png;base64,AQID" }
        assertTrue(result.contains("data-web-bubble-scale=\"1.25\""))
        assertTrue(result.contains(options))
        assertTrue(result.endsWith("尾部"))
        val encoded = result.substringAfter("src=\"data:image/svg+xml;base64,").substringBefore(",{\"")
        val decoded = String(Base64.getDecoder().decode(encoded))
        assertEquals(3001, Regex("<path").findAll(decoded).count())
        assertTrue(decoded.contains("data:image/png;base64,AQID"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsExcessiveViewport() {
        WebSvgImage.selfContained("<svg width='999999999' height='2'/>") { null }
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsExcessiveNesting() {
        WebSvgImage.selfContained("<svg>" + "<g>".repeat(40) + "</g>".repeat(40) + "</svg>") { null }
    }
    @Test fun rejectsCredentialsControlsAndSchemes() {
        listOf("https://u:p@host/a", "https://host/a\n", "file:///x", "http://host/a%0d%0aX").forEach {
            assertFalse(it, WebSvgImage.isRemoteImageUrl(it))
        }
        assertTrue(WebSvgImage.isRemoteImageUrl("https://example.com/a.png?q=1"))
    }
    @Test fun unavailableAvatarLeavesNoBrokenImageReference() {
        val result = WebSvgImage.selfContained("<svg><image href='https://example.com/missing'/><text>作者</text></svg>") { null }
        assertFalse(result.contains("<image"))
        assertTrue(result.contains("作者"))
    }
    @Test fun embeddedAvatarMustPassTheRasterValidator() {
        var calls = 0
        val result = WebSvgImage.selfContained("<svg><image href='data:image/png;base64,AQID'/></svg>") { calls++; null }
        assertEquals(1, calls)
        assertFalse(result.contains("<image"))
    }
    @Test fun preservesOptionsAndNativeAuthorAvatar() {
        val card = """{"v":1,"kind":"authorSay","authorName":"作者","avatarUrl":"https://example.com/a","text":"完整正文","groups":[],"replyCount":0,"footer":""}"""
        val raw = "native://review,{\"nativeCard\":\"${Base64.getEncoder().encodeToString(card.toByteArray())}\",\"pclick\":\"inert()\"}"
        val converted = WebSvgImage.transformSource(raw) { "data:image/png;base64,AQID" }
        assertTrue(converted.startsWith("data:image/svg+xml;base64,"))
        assertEquals(raw.substringAfter(",{  ", raw.substringAfter(",{")), converted.substringAfter(",{"))
        val svg = String(Base64.getDecoder().decode(converted.substringBefore(",{").substringAfter("base64,")))
        assertTrue(svg.contains("data:image/png;base64,AQID"))
        assertTrue(svg.contains("完整正文"))
    }
}
