package io.legado.app.ui.widget.dialog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogPagesTest {
    @Test
    fun `empty and short documents remain a single unchanged page`() {
        assertEquals(listOf(UpdateLogPages.Page("", 1)), UpdateLogPages.split(""))
        val markdown = "# 更新日志\n\n**2026/12/5**\n\n- 更新\n"
        assertEquals(listOf(UpdateLogPages.Page(markdown, 1)), UpdateLogPages.split(markdown, markdown.length))
    }

    @Test
    fun `pages preserve all bytes and keep dated sections together`() {
        val sections = (1..8).joinToString("") { day ->
            "**2026/12/$day**\r\n\r\n" + "- entry $day\r\n".repeat(30) + "\r\n"
        }
        val content = "# 更新日志\r\n\r\n" + sections
        val pages = UpdateLogPages.split(content, 180)

        assertTrue(pages.size > 1)
        assertEquals(content, pages.joinToString("") { it.text })
        assertEquals(1, pages.first().startLine)
        pages.forEach { page ->
            val dates = (1..8).filter { "**2026/12/$it**" in page.text }
            assertTrue("a dated section must not be split", dates.size <= 1)
        }
        pages.zipWithNext().forEach { (first, next) ->
            assertEquals(first.startLine + first.text.count { it == '\n' }, next.startLine)
        }
    }

    @Test
    fun `code fence does not split a fake date heading`() {
        val content = """# Log

```md
**2026/12/1**
- example only
```

**2026/12/2**
- actual entry
"""
        val pages = UpdateLogPages.split(content, 10)

        assertEquals(content, pages.joinToString("") { it.text })
        assertTrue(pages.none { it.text.contains("**2026/12/1**") && !it.text.contains("```md") })
    }

    @Test
    fun `documents without date headings are still split losslessly`() {
        val content = (1..20).joinToString("\n\n") { "paragraph $it\ntext" }
        val pages = UpdateLogPages.split(content, 30)

        assertTrue(pages.size > 1)
        assertEquals(content, pages.joinToString("") { it.text })
    }
}
