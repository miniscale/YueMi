package io.legado.app.ui.book.read

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ImageTagEditorDocumentTest {

    private val firstTag = """<img src="dp:1,{"pclick":"showBrowser(1)","status":"normal"}">"""
    private val secondTag = """<img src="dp:2,{"status":"normal"}">"""
    private val thirdTag = """<img class="bubble" src="dp:3">"""

    @Test
    fun `source round trips without rewriting tags or surrounding text`() {
        val image = """<img src="https://example.com/a.png">"""
        val source = "  甲\r\n$firstTag\n乙$image$secondTag  "
        val document = ImageTagEditorDocument(source)

        assertEquals("  甲\r\n\n乙  ", document.text)
        assertEquals(source, document.source)
        assertEquals(source, ImageTagEditorDocument(document.source).source)
    }

    @Test
    fun `empty source remains empty`() {
        val document = ImageTagEditorDocument("")

        assertEquals("", document.text)
        assertEquals("", document.source)
        assertEquals(0, document.visibleOffset(0))
        assertEquals(0, document.sourceOffset(0))
    }

    @Test
    fun `tag only source keeps every tag while displaying nothing`() {
        val source = firstTag + secondTag + firstTag
        val document = ImageTagEditorDocument(source)

        assertEquals("", document.text)
        assertEquals(source, document.source)
        assertEquals(source.length, document.sourceOffset(0))
        for (offset in 0..source.length) {
            assertEquals(0, document.visibleOffset(offset))
        }
    }

    @Test
    fun `ordinary images are hidden while ordinary dp text remains visible`() {
        val source = """dp:1 <img src="https://example.com/a.png, {"pclick":"dp:3"}">""" +
            """<img src="https://example.com/dp:2.png"> <p>dp:3</p>"""
        val document = ImageTagEditorDocument(source)

        assertEquals("dp:1  <p>dp:3</p>", document.text)
        assertEquals(source, document.source)
    }

    @Test
    fun `editing before and after a tag preserves its source`() {
        val document = ImageTagEditorDocument("甲${firstTag}乙")

        document.replace(0, 1, "开头")
        document.replace(2, 3, "结尾")

        assertEquals("开头结尾", document.text)
        assertEquals("开头${firstTag}结尾", document.source)
    }

    @Test
    fun `insertion at an anchor leaves existing tags before inserted text`() {
        val document = ImageTagEditorDocument("a${firstTag}${secondTag}b")

        document.replace(1, 1, "新")

        assertEquals("a新b", document.text)
        assertEquals("a${firstTag}${secondTag}新b", document.source)
    }

    @Test
    fun `insertion at either end keeps edge tags at their anchors`() {
        val document = ImageTagEditorDocument("${firstTag}ab$secondTag")

        document.replace(0, 0, "[")
        document.replace(document.text.length, document.text.length, "]")

        assertEquals("[ab]", document.text)
        assertEquals("${firstTag}[ab${secondTag}]", document.source)
    }

    @Test
    fun `replacement moves interior tags to its end in original order`() {
        val document = ImageTagEditorDocument("ab${firstTag}cd${secondTag}ef")

        document.replace(1, 5, "XYZ")

        assertEquals("aXYZf", document.text)
        assertEquals("aXYZ${firstTag}${secondTag}f", document.source)
    }

    @Test
    fun `tags on replacement boundaries stay before and after replacement`() {
        val document = ImageTagEditorDocument("a${firstTag}bc${secondTag}d")

        document.replace(1, 3, "XYZ")

        assertEquals("aXYZd", document.text)
        assertEquals("a${firstTag}XYZ${secondTag}d", document.source)
    }

    @Test
    fun `deleting across tags keeps them at the deletion boundary`() {
        val document = ImageTagEditorDocument("ab${firstTag}cd${secondTag}ef")

        document.replace(1, 5, "")

        assertEquals("af", document.text)
        assertEquals("a${firstTag}${secondTag}f", document.source)
    }

    @Test
    fun `deleting all visible text keeps edge interior and duplicate tags`() {
        val tags = listOf(firstTag, secondTag, firstTag, thirdTag)
        val document = ImageTagEditorDocument("${tags[0]}甲${tags[1]}乙${tags[2]}丙${tags[3]}")

        document.replace(0, document.text.length, "")

        assertEquals("", document.text)
        assertEquals(tags.joinToString(""), document.source)
    }

    @Test
    fun `repeated text is edited by visible offsets rather than searching content`() {
        val document = ImageTagEditorDocument("same${firstTag}same${secondTag}same")

        document.replace(4, 8, "edit")
        document.replace(8, 12, "last")

        assertEquals("sameeditlast", document.text)
        assertEquals("same${firstTag}edit${secondTag}last", document.source)
    }

    @Test
    fun `pasted dp tags are hidden and retained alongside existing tags`() {
        val document = ImageTagEditorDocument("A${firstTag}B")

        document.replace(1, 1, "甲${secondTag}乙")

        assertEquals("A甲乙B", document.text)
        assertEquals("A${firstTag}甲${secondTag}乙B", document.source)
    }

    @Test
    fun `pasted tags precede retained interior tags at replacement end`() {
        val document = ImageTagEditorDocument("a${firstTag}b")

        document.replace(0, 2, "x${secondTag}y$thirdTag")

        assertEquals("xy", document.text)
        assertEquals("x${secondTag}y${thirdTag}$firstTag", document.source)
    }

    @Test
    fun `pasting only tags adds hidden source without visible characters`() {
        val document = ImageTagEditorDocument("")

        document.replace(0, 0, firstTag + secondTag)

        assertEquals("", document.text)
        assertEquals(firstTag + secondTag, document.source)
    }

    @Test
    fun `later edits still preserve newly pasted tags`() {
        val document = ImageTagEditorDocument("ab")
        document.replace(1, 1, "x${firstTag}y${secondTag}")

        document.replace(0, document.text.length, "新正文")

        assertEquals("新正文", document.text)
        assertEquals("新正文${firstTag}$secondTag", document.source)
        assertEquals(document.text, ImageTagEditorDocument(document.source).text)
    }

    @Test
    fun `empty replacement at an anchor does not move tags`() {
        val source = "a${firstTag}${secondTag}b"
        val document = ImageTagEditorDocument(source)

        document.replace(1, 1, "")

        assertEquals("ab", document.text)
        assertEquals(source, document.source)
    }

    @Test
    fun `replacing all visible text with itself preserves exact source`() {
        val source = "ab${firstTag}cd${secondTag}ef"
        val document = ImageTagEditorDocument(source)

        document.replace(0, document.text.length, document.text)

        assertEquals("abcdef", document.text)
        assertEquals(source, document.source)
    }

    @Test
    fun `replacing unchanged subrange across a tag preserves its anchor`() {
        val source = "ab${firstTag}cd${secondTag}ef"
        val document = ImageTagEditorDocument(source)

        document.replace(1, 5, "bcde")

        assertEquals("abcdef", document.text)
        assertEquals(source, document.source)
    }

    @Test
    fun `pasting unchanged visible text with a new tag does not move old anchors`() {
        val document = ImageTagEditorDocument("a${firstTag}bc")

        document.replace(0, 3, "ab${secondTag}c")

        assertEquals("abc", document.text)
        assertEquals("a${firstTag}b${secondTag}c", document.source)
    }

    @Test
    fun `source offsets inside tags collapse to anchors using UTF16 offsets`() {
        val source = "${firstTag}a${secondTag}${thirdTag}😀$firstTag"
        val document = ImageTagEditorDocument(source)
        val expected = List(firstTag.length) { 0 } + listOf(0) +
            List(secondTag.length + thirdTag.length) { 1 } + listOf(1, 2) +
            List(firstTag.length) { 3 } + listOf(3)

        assertEquals("a😀", document.text)
        assertEquals(source.length + 1, expected.size)
        expected.forEachIndexed { offset, visibleOffset ->
            assertEquals("source offset $offset", visibleOffset, document.visibleOffset(offset))
        }
    }

    @Test
    fun `visible offsets map after all tags on the same anchor`() {
        val document = ImageTagEditorDocument("${firstTag}a${secondTag}${thirdTag}😀$firstTag")
        val middleOffset = firstTag.length + 1 + secondTag.length + thirdTag.length

        assertEquals(firstTag.length, document.sourceOffset(0))
        assertEquals(middleOffset, document.sourceOffset(1))
        assertEquals(middleOffset + 1, document.sourceOffset(2))
        assertEquals(document.source.length, document.sourceOffset(3))
        for (offset in 0..document.text.length) {
            assertEquals(offset, document.visibleOffset(document.sourceOffset(offset)))
        }
    }

    @Test
    fun `current page anchor locates visible text after markup and hidden images`() {
        val pageText = "当前页面的长段落锚点用于定位正文内容，不依赖排版字符偏移。"
        val source = "<p>前页正文</p>$firstTag<p><font color=\"red\">$pageText</font>后续正文</p>"
        val document = ImageTagEditorDocument(source)
        val sourceOffset = document.sourceOffsetForPage(pageText, fallback = 2)

        assertEquals(source.indexOf(pageText), sourceOffset)
        assertEquals(source.indexOf(pageText) - firstTag.length, document.visibleOffset(sourceOffset))
        assertEquals(source.indexOf("正文"), document.sourceOffsetForPage("页面不在源文中的文本", fallback = 2))
    }

    @Test
    fun `current page starts at its short first paragraph instead of a longer later paragraph`() {
        val first = "FIRSTPARAGRAPH"
        val second = "abcdefgh".repeat(8)
        val source = "<p>previous page</p><p>$first</p><p>$second</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf(first), document.sourceOffsetForPage("$first\n$second", 13))
    }

    @Test
    fun `short dialogue page maps past a large hidden image`() {
        val image = "<img src=\"data:image/svg+xml;base64,${"QUJD".repeat(32768)}\">"
        val source = "$image<p>short</p><p>reply</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf("short"), document.sourceOffsetForPage("short\nreply", 7))
    }

    @Test
    fun `whole page context distinguishes repeated short first paragraphs`() {
        val source = "<p>yes</p><p>earlier answer</p>$firstTag<p>yes</p><p>later answer</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.lastIndexOf("yes"), document.sourceOffsetForPage("yes\nlater answer", 5))
    }

    @Test
    fun `page anchor decodes entities and ignores inline markup and layout whitespace`() {
        val source = "<p>before</p>$firstTag<p>A&amp;B <b>短</b>对白</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf("A&amp;B"), document.sourceOffsetForPage("A&B\n短对白", 2))
    }

    @Test
    fun `repeated page matches compare positions with layout whitespace retained`() {
        val page = "重复页面的完整正文"
        val source = " \t".repeat(120) + page + "\n" + "中".repeat(240) + "\n" + page
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf(page), document.sourceOffsetForPage(page, source.indexOf(page)))
        assertEquals(source.lastIndexOf(page), document.sourceOffsetForPage(page, source.lastIndexOf(page)))
    }

    @Test
    fun `unmatched page maps layout hint through entities markup and hidden images`() {
        val source = "$firstTag<p>A&amp;B \n next</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf("next"), document.sourceOffsetForPage("unmatched", 6))
        assertEquals(source, document.source)
    }

    @Test
    fun `empty page maps a whitespace retaining layout hint rather than a compact index`() {
        val source = "$firstTag<p>A&amp;B \n next</p>"
        val document = ImageTagEditorDocument(source)

        assertEquals(source.indexOf("next"), document.sourceOffsetForPage(" \n", 6))
        assertEquals(source.length, document.sourceOffsetForPage("", Int.MAX_VALUE))
    }

    @Test
    fun `both offset mappings reflect replacements and newly pasted tags`() {
        val document = ImageTagEditorDocument("a${firstTag}bc${secondTag}d")
        document.replace(0, 3, "XY$thirdTag")

        assertEquals("XYd", document.text)
        assertEquals("XY${thirdTag}${firstTag}${secondTag}d", document.source)
        assertEquals(1, document.sourceOffset(1))
        assertEquals(2 + thirdTag.length + firstTag.length + secondTag.length, document.sourceOffset(2))
        for (offset in 2..document.sourceOffset(2)) {
            assertEquals(2, document.visibleOffset(offset))
        }
        for (offset in 0..document.text.length) {
            assertEquals(offset, document.visibleOffset(document.sourceOffset(offset)))
        }
    }

    @Test
    fun `a dp tag completed across an edit boundary is recognized`() {
        val document = ImageTagEditorDocument("前<img src=\"dp:")

        document.replace(document.text.length, document.text.length, """2,{"status":"normal"}">后""")

        assertEquals("前后", document.text)
        assertEquals("前${secondTag}后", document.source)
    }

    @Test
    fun `incomplete tags remain visible and source is never normalized`() {
        val source = """前<img src="dp:1,{"status":"normal"}"""
        val document = ImageTagEditorDocument(source)

        assertEquals(source, document.text)
        assertEquals(source, document.source)
    }

    @Test
    fun `all reader image sources are hidden and preserved byte for byte`() {
        val images = listOf(
            """<img src="https://example.com/picture.jpg">""",
            """<img src="file:///books/illustration.png">""",
            """<img src="content://books/image/1">""",
            """<img src="data:image/png;base64,aGVsbG8=">""",
            """<img src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=,{"style":"TEXT","click":"showBrowser(1)"}">""",
            firstTag,
        )
        for (image in images) {
            val source = "前${image}后"
            val document = ImageTagEditorDocument(source)

            assertEquals("前后", document.text)
            assertEquals(source, document.source)
            assertEquals(1, document.visibleOffset(1 + image.length / 2))
            assertEquals(1 + image.length, document.sourceOffset(1))
        }
    }

    @Test
    fun `mixed image sources retain their anchors through edits and reopening`() {
        val svg = """<img src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=,{"style":"TEXT","click":"showBrowser(2)"}">"""
        val remote = """<img src="https://example.com/picture.jpg">"""
        val document = ImageTagEditorDocument("甲${svg}乙${firstTag}丙$remote")

        document.replace(0, 1, "开头")
        document.replace(3, 4, "结尾")

        assertEquals("开头乙结尾", document.text)
        assertEquals("开头${svg}乙${firstTag}结尾$remote", document.source)
        assertEquals(document.text, ImageTagEditorDocument(document.source).text)
    }

    @Test
    fun `pasted non dp images hide without losing their click options`() {
        val svg = """<img src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=,{"style":"TEXT","click":"showBrowser(3)"}">"""
        val remote = """<img src="https://example.com/picture.jpg">"""
        val document = ImageTagEditorDocument("A${firstTag}B")

        document.replace(1, 1, "甲${svg}乙$remote")

        assertEquals("A甲乙B", document.text)
        assertEquals("A${firstTag}甲${svg}乙${remote}B", document.source)
    }

    @Test
    fun `large embedded svg is hidden while its full payload survives editing`() {
        val payload = "QUJD".repeat(32_768)
        val image = """<img src="data:image/svg+xml;base64,$payload,{"style":"TEXT","click":"showBrowser(5)"}">"""
        val document = ImageTagEditorDocument("前${image}后")

        assertEquals("前后", document.text)
        document.replace(0, 1, "修改")

        assertEquals("修改后", document.text)
        assertEquals("修改${image}后", document.source)
        assertEquals(2 + image.length, document.sourceOffset(2))
    }

    @Test
    fun `editing beside a large hidden svg does not allocate its payload per replacement`() {
        val payload = "QUJD".repeat(32_768)
        val image = """<img src="data:image/svg+xml;base64,$payload,{"style":"TEXT","click":"showBrowser(5)"}">"""
        val document = ImageTagEditorDocument("前${image}后")
        // Android 编译桩不含 JDK 管理 API；仅在本地 JVM 运行时反射读取分配量。
        val bean = Class.forName("java.lang.management.ManagementFactory")
            .getMethod("getThreadMXBean").invoke(null)
        val beanType = Class.forName("com.sun.management.ThreadMXBean")
        assumeTrue(beanType.getMethod("isThreadAllocatedMemorySupported").invoke(bean) == true)
        beanType.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType)
            .invoke(bean, true)
        val allocatedBytes = beanType.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val threadId = Thread.currentThread().id
        val before = allocatedBytes.invoke(bean, threadId) as Long
        repeat(50) { index ->
            document.replace(0, document.text.length - 1, "x".repeat(index % 7 + 1))
        }
        val allocated = (allocatedBytes.invoke(bean, threadId) as Long) - before

        println("50 edits allocated $allocated bytes for a ${payload.length}-character hidden image")
        assertTrue("hidden image was repeatedly copied: allocated=$allocated", allocated < payload.length * 8L)
        assertTrue(document.source.contains(image))
    }

    @Test(timeout = 5_000)
    fun `page projection bounds entity scans across many bare ampersands`() {
        val prefix = "&".repeat(500_000)
        val document = ImageTagEditorDocument("${prefix}尾页&amp;正文")

        assertEquals(prefix.length, document.sourceOffsetForPage("尾页&正文", prefix.length))
        assertEquals(prefix.length + 7, document.sourceOffsetForPage("正文", prefix.length + 3))
    }

    @Test
    fun `invalid visible ranges are rejected without changing the document`() {
        val source = "a${firstTag}b"
        val document = ImageTagEditorDocument(source)

        assertThrows(IllegalArgumentException::class.java) { document.replace(-1, 0, "x") }
        assertThrows(IllegalArgumentException::class.java) { document.replace(0, 3, "x") }
        assertThrows(IllegalArgumentException::class.java) { document.replace(2, 1, "x") }
        assertEquals(source, document.source)
        assertEquals("ab", document.text)
    }

    @Test
    fun `invalid mapping offsets are rejected`() {
        val document = ImageTagEditorDocument("a${firstTag}b")

        assertThrows(IllegalArgumentException::class.java) { document.visibleOffset(-1) }
        assertThrows(IllegalArgumentException::class.java) {
            document.visibleOffset(document.source.length + 1)
        }
        assertThrows(IllegalArgumentException::class.java) { document.sourceOffset(-1) }
        assertThrows(IllegalArgumentException::class.java) {
            document.sourceOffset(document.text.length + 1)
        }
    }
}
