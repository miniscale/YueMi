package io.legado.app.utils

import android.text.TextUtils
import com.google.gson.Gson
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.model.analyzeRule.AnalyzeRule
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.just
import io.mockk.Runs
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 默认与定制反序列化路径都必须保留书源对象的键值、顺序及数字语义。 */
class GsonMapCompatibilityTest {
    @Before
    fun setUp() {
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkObject(FlowLogRecorder)
        every { FlowLogRecorder.isEnabled } returns false
        every { FlowLogRecorder.logRuleExecution(any(), any(), any(), any(), any(), any(), any()) } just Runs
    }

    @After
    fun tearDown() {
        unmockkObject(FlowLogRecorder)
        unmockkStatic(TextUtils::class)
    }

    @Test
    fun defaultObjectPreservesNestedValuesAndOrder() {
        val map = Gson().fromJson(
            """{"title":"书名","nested":{"count":2},"items":["甲","乙"]}""",
            Any::class.java
        ) as Map<*, *>
        assertEquals(listOf("title", "nested", "items"), map.keys.toList())
        assertEquals("书名", map["title"])
        assertEquals(2.0, (map["nested"] as Map<*, *>)["count"])
        assertEquals(listOf("甲", "乙"), map["items"])
    }

    @Test
    fun sourceRulesReadDefaultAndCustomMaps() {
        val json = """{"title":"书名","items":["甲","乙"]}"""
        val inputs = listOf(
            Gson().fromJson(json, Any::class.java),
            GSON.fromJsonObject<Map<String, Any?>>(json).getOrThrow(),
        )
        for (input in inputs) {
            val analyzer = AnalyzeRule()
            assertEquals("书名", analyzer.getString(listOf(analyzer.SourceRule("title")), input))
            assertEquals(
                listOf("甲", "乙"),
                analyzer.getStringList(listOf(analyzer.SourceRule("items")), input)
            )
            assertEquals("", analyzer.getString(listOf(analyzer.SourceRule("missing")), input))
            assertNull(analyzer.getStringList(listOf(analyzer.SourceRule("missing")), input))
            assertEquals("书名", analyzer.getString("$.title", input))
            assertEquals(
                listOf("甲", "乙"),
                analyzer.getStringList("$.items[*]", input)
            )
            assertEquals("书名", analyzer.getString("@Json:$.missing||$.title", input))
            assertEquals("书名", analyzer.getString(analyzer.splitSourceRule("$.title"), input, unescape = false))
        }
    }

    @Test
    fun discoveryJsonListKeepsNameAuthorAndUrl() {
        val analyzer = AnalyzeRule().setContent(
            """{"items":[{"bName":"书名","author":"作者","id":"123"}]}"""
        )
        val name = analyzer.splitSourceRule("$.bName||$.BookName")
        val author = analyzer.splitSourceRule("$.author")
        val url = analyzer.splitSourceRule("$.id")
        val items = analyzer.getElements("$.items[*]")
        assertEquals(1, items.size)
        analyzer.setContent(items.first())
        assertEquals("书名", analyzer.getString(name))
        assertEquals("作者", analyzer.getString(author))
        assertEquals("123", analyzer.getString(url))
        assertEquals(listOf("书名"), analyzer.getStringList(name))
    }

    @Test
    fun objectRulesKeepReplacementAndLaterJsStages() {
        val analyzer = AnalyzeRule()
        val input = linkedMapOf("title" to "旧书名", "items" to listOf("旧甲", "旧乙"))
        assertEquals("新书名", analyzer.getString("title##旧##新", input))
        assertEquals(listOf("新甲", "新乙"), analyzer.getStringList("items##旧##新", input))
        assertEquals("旧书名!", analyzer.getString("title<js>result + '!'</js>", input))
        assertEquals("旧书名", analyzer.getString("@js:result.get('title')", input))
    }

    @Test
    fun jsonStringItemsAndCategoryListsStillWork() {
        val analyzer = AnalyzeRule().setContent("""{"categories":[{"name":"玄幻","url":"/cat/1"}]}""")
        val item = analyzer.getElements("$.categories[*]").single()
        analyzer.setContent(item)
        assertEquals("玄幻", analyzer.getString("$.name"))
        assertEquals("/cat/1", analyzer.getString("@Json:$.url"))
        analyzer.setContent("""{"name":"独立字符串"}""")
        assertEquals("独立字符串", analyzer.getString("$.name"))
        analyzer.setContent("<div><a href='/book'>HTML书名</a></div>")
        assertEquals("HTML书名", analyzer.getString("a@text"))
        assertEquals("HTML书名", analyzer.getString("@XPath://a/text()"))
    }

    @Test
    fun customMapPreservesIntegerAndFractionalNumbers() {
        val map = GSON.fromJsonObject<Map<String, Any?>>(
            """{"count":2,"nested":{"ratio":1.5},"items":[3]}"""
        ).getOrThrow()
        assertEquals(2L, map["count"])
        assertEquals(1.5, (map["nested"] as Map<*, *>)["ratio"])
        assertEquals(listOf(3L), map["items"])
    }
}
