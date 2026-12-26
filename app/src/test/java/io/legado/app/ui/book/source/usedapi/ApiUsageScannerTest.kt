package io.legado.app.ui.book.source.usedapi

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ApiUsageScannerTest {
    @Test
    fun `命中目录链接和正文标题时使用编辑器字段键并忽略伪键`() = runTest {
        val hits = ajaxLocations(
            """{
                "ruleToc":{"chapterUrl":"java.ajax(url)","preCheckJs":"java.ajax(wrong)"},
                "ruleContent":{"title":"java.ajax(text)","ChapterName":"java.ajax(wrong)"}
            }"""
        )
        assertEquals(
            listOf(
                ApiUsageLocation("toc", "chapterUrl", "java.ajax(url)"),
                ApiUsageLocation("content", "title", "java.ajax(text)"),
            ),
            hits,
        )
    }

    @Test
    fun `搜索和发现地址只读顶层且数组按字符串元素逐条定位`() = runTest {
        val hits = ajaxLocations(
            """{
                "searchUrl":"ajax(search)","exploreUrl":"ajax(explore)",
                "ruleSearch":{"searchUrl":"ajax(wrong)"},
                "ruleExplore":{"exploreUrl":"ajax(wrong)"},
                "ruleBookInfo":{"downloadUrls":["ajax(a)",null,42,"ajax(b)"]},
                "ruleToc":null
            }"""
        )
        assertEquals(
            listOf(
                ApiUsageLocation("search", "searchUrl", "ajax(search)"),
                ApiUsageLocation("explore", "exploreUrl", "ajax(explore)"),
                ApiUsageLocation("info", "downloadUrls", "ajax(a)"),
                ApiUsageLocation("info", "downloadUrls", "ajax(b)"),
            ),
            hits,
        )
    }

    private fun ajaxLocations(json: String) = ApiUsageScanner.scan(json)
        .single { it.type == ApiType.FUNCTION }.items.single { it.name == "ajax" }.locations
}
