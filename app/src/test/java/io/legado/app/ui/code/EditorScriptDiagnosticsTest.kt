package io.legado.app.ui.code

import org.junit.Assert.*
import org.junit.Test

class EditorScriptDiagnosticsTest {
    @Test
    fun checksWithoutExecutingAndReportsOriginalLocation() {
        assertTrue(EditorScriptDiagnostics.check("while(true) {}", true).isEmpty())
        val error = EditorScriptDiagnostics.check("const ok = 1;\nconst broken = ;", true).single()
        assertEquals(1, error.line)
        assertTrue(error.message.isNotBlank())
    }

    @Test
    fun rejectsUnclosedScriptBlock() {
        val error = EditorScriptDiagnostics.check("@css:div\n<js>const a = 1;", false).single()
        assertEquals(1, error.line)
        assertTrue(error.message.contains("</js>"))
    }

    @Test
    fun ignoresSelectorsAndMapsEmbeddedJavascript() {
        assertTrue(EditorScriptDiagnostics.check("@css:div@text", false).isEmpty())
        val error = EditorScriptDiagnostics.check("@css:div@text\n<js>\nconst a = ;\n</js>", false).single()
        assertEquals(2, error.line)
        assertTrue(EditorScriptDiagnostics.check("@js:result + 'ok'", false).isEmpty())
    }
}
