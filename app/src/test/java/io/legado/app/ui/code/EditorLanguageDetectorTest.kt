package io.legado.app.ui.code

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorLanguageDetectorTest {
    @Test
    fun detectsHtmlFragmentsAndDocuments() {
        listOf("<div>正文</div>", "<!DOCTYPE html><html></html>", "\uFEFF  <body>正文</body>").forEach {
            assertEquals("text.html.basic", EditorLanguageDetector.detect(it))
        }
    }

    @Test
    fun detectsMarkdownWithoutMistakingRulesForMarkdown() {
        assertEquals("text.html.markdown", EditorLanguageDetector.detect("# 标题\n\n正文"))
        assertEquals("text.html.markdown", EditorLanguageDetector.detect("```js\nlet a = 1;\n```"))
        listOf("##正文.*", "//div[@class='book']", "@css:div@text", "@js:java.getString('title')", "<js>result</js>").forEach {
            assertEquals("source.js", EditorLanguageDetector.detect(it))
        }
    }

    @Test
    fun scriptFieldAndScriptFileTakePriorityOverMarkupInStrings() {
        assertEquals("source.js", EditorLanguageDetector.detect("<div>模板</div>", fieldKey = "webJs"))
        assertEquals("source.js", EditorLanguageDetector.detect("# 标题", forceJavaScript = true))
        assertEquals("source.js", EditorLanguageDetector.detect("const html = '<div>正文</div>';"))
    }

    @Test
    fun ambiguousContentUsesCallerHintAndSamplingIsBounded() {
        assertEquals("text.html.markdown", EditorLanguageDetector.detect("正文", "text.html.markdown"))
        assertEquals("source.js", EditorLanguageDetector.detect(""))
        assertEquals("source.js", EditorLanguageDetector.detect("x".repeat(100_000) + "\n# 标题"))
    }
}
