package io.legado.app.ui.code

import com.google.gson.JsonParser
import com.google.gson.JsonSyntaxException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorCodeFormatterTest {
    @Test
    fun preservesSelectorsAndFormatsAllEmbeddedBlocks() = runTest {
        val source = "  @css:div@text\n<js>a</js> && <js>b</js>  "
        assertEquals("  @css:div@text\n<js>\nA\n</js> && <js>\nB\n</js>  ",
            EditorCodeFormatter.formatJavaScript(source, false) { it.uppercase() })
        assertEquals("@css:div@text", EditorCodeFormatter.formatJavaScript("@css:div@text", false) { error("不得格式化选择器") })
    }

    @Test
    fun plainScriptDoesNotTreatMarkersInsideStringsAsRules() = runTest {
        val source = "const s = '<js>a</js>';"
        assertEquals("formatted", EditorCodeFormatter.formatJavaScript(source, true) {
            assertEquals(source, it)
            "formatted"
        })
    }

    @Test
    fun formatsJsonResponseWithoutChangingValues() {
        val source = """{"code":0,"msg":"success","data":{"page":1,"size":1,"total":0,"left":0,"isEnd":true,"paragraph":"《姐姐，我也要一起当女仆吗？》第357章 中门对x（八千四百字大章）","comments":[],"roles":[]}}"""
        val formatted = EditorCodeFormatter.formatJson(source)
        assertTrue(formatted.contains('\n'))
        assertEquals(JsonParser.parseString(source), JsonParser.parseString(formatted))
        assertEquals(formatted, EditorCodeFormatter.formatJson(formatted))
    }

    @Test
    fun jsonPreservesNullsLargeNumbersAndStringContent() {
        val source = """[{"value":null,"id":123456789012345678901234567890,"text":"<js>\\\"你好\\\"</js>&"},true,[]]"""
        val formatted = EditorCodeFormatter.formatJson(source)
        assertTrue(formatted.contains("\"value\": null"))
        assertTrue(formatted.contains("123456789012345678901234567890"))
        assertTrue(formatted.contains("<js>"))
        assertEquals(JsonParser.parseString(source), JsonParser.parseString(formatted))
    }

    @Test(expected = JsonSyntaxException::class)
    fun invalidJsonDoesNotProducePartialResult() {
        EditorCodeFormatter.formatJson("""{"code":0""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedBlockDoesNotProducePartialResult() = runTest {
        EditorCodeFormatter.formatJavaScript("<js>a", false) { it }
    }
}
