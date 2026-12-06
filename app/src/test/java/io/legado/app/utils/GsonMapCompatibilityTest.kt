package io.legado.app.utils

import com.google.gson.Gson
import io.legado.app.model.analyzeRule.AnalyzeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 默认与定制反序列化路径都必须保留书源对象的键值、顺序及数字语义。 */
class GsonMapCompatibilityTest {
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
        }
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
