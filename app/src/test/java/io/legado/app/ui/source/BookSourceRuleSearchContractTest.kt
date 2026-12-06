package io.legado.app.ui.source

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookSourceRuleSearchContractTest {

    @Test
    fun `catalog exposes the six book source tabs and title rule`() {
        assertEquals(
            mapOf(
                "base" to "基本",
                "search" to "搜索",
                "explore" to "发现",
                "info" to "详情",
                "toc" to "目录",
                "content" to "正文"
            ),
            BookSourceRuleSearchContract.tabNames
        )
        assertTrue(BookSourceRuleSearchContract.tabFields.getValue("content").contains("title" to "章节名称规则"))
        assertTrue(BookSourceRuleSearchContract.tabFields.getValue("content").none { it.first == "ChapterName" })
    }

    @Test
    fun `value lookup follows book source json contract`() {
        val source = JsonParser.parseString(
            """{
                "bookSourceName":"测试源",
                "searchUrl":"https://example.test/search",
                "exploreUrl":"https://example.test/explore",
                "ruleSearch":{"name":"搜索书名"},
                "ruleExplore":{"name":"发现书名"},
                "ruleBookInfo":{"name":"详情书名"},
                "ruleToc":{"chapterName":"目录章节"},
                "ruleContent":{"title":"正文中的章节名","content":"正文内容"}
            }"""
        ).asJsonObject

        assertEquals("测试源", BookSourceRuleSearchContract.getFieldValue(source, "base", "bookSourceName"))
        assertEquals("https://example.test/search", BookSourceRuleSearchContract.getFieldValue(source, "search", "searchUrl"))
        assertEquals("搜索书名", BookSourceRuleSearchContract.getFieldValue(source, "search", "name"))
        assertEquals("https://example.test/explore", BookSourceRuleSearchContract.getFieldValue(source, "explore", "exploreUrl"))
        assertEquals("发现书名", BookSourceRuleSearchContract.getFieldValue(source, "explore", "name"))
        assertEquals("详情书名", BookSourceRuleSearchContract.getFieldValue(source, "info", "name"))
        assertEquals("目录章节", BookSourceRuleSearchContract.getFieldValue(source, "toc", "chapterName"))
        assertEquals("正文中的章节名", BookSourceRuleSearchContract.getFieldValue(source, "content", "title"))
        assertNull(BookSourceRuleSearchContract.getFieldValue(source, "content", "ChapterName"))
    }

    @Test
    fun `null and missing values are skipped while structured values keep json form`() {
        val source = JsonParser.parseString(
            """{"nullable":null,"header":{"User-Agent":"reader"},"ruleContent":{"content":null}}"""
        ).asJsonObject

        assertNull(BookSourceRuleSearchContract.getFieldValue(source, "base", "nullable"))
        assertEquals("{\"User-Agent\":\"reader\"}", BookSourceRuleSearchContract.getFieldValue(source, "base", "header"))
        assertNull(BookSourceRuleSearchContract.getFieldValue(source, "content", "content"))
        assertNull(BookSourceRuleSearchContract.getFieldValue(source, "missing", "value"))
        assertNull(BookSourceRuleSearchContract.getFieldValue(source, "base", "missing"))
    }
}
