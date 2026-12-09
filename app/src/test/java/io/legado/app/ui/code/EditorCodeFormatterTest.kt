package io.legado.app.ui.code

import kotlinx.coroutines.test.runTest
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

    @Test(expected = IllegalArgumentException::class)
    fun malformedBlockDoesNotProducePartialResult() = runTest {
        EditorCodeFormatter.formatJavaScript("<js>a", false) { it }
    }
}
