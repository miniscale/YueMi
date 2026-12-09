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
    fun detectsJsonObjectsAndArrays() {
        listOf(
            "{}", "[]", "  {\"name\": \"阅读\"}", "[{\"enabled\": true}]",
            "[1, 2, 3]", "[\"a\", null, false]", "\uFEFF\n{\"books\": []}",
            "{\"text\": \"# 标题\"}"
        ).forEach {
            assertEquals("source.json", EditorLanguageDetector.detect(it))
        }
    }

    @Test
    fun jsonDetectionPreservesScriptContextAndCallerHint() {
        val json = "{\"name\": \"阅读\"}"
        assertEquals("source.js", EditorLanguageDetector.detect(json, fieldKey = "mainJs"))
        assertEquals("source.js", EditorLanguageDetector.detect(json, forceJavaScript = true))
        assertEquals("source.json", EditorLanguageDetector.detect("", "source.json"))
        listOf("{name: '阅读'}", "[java.getString('title')]", "const items = [1];").forEach {
            assertEquals("source.js", EditorLanguageDetector.detect(it))
        }
    }

    @Test
    fun jsonDetectionHandlesLongAndEscapedKeysWithinSampleLimit() {
        assertEquals("source.json", EditorLanguageDetector.detect("{\"" + "a".repeat(10_000) + "\": 1}"))
        assertEquals("source.js", EditorLanguageDetector.detect("{\"" + "a".repeat(100_000)))
        assertEquals("source.json", EditorLanguageDetector.detect("{\"a\\\"b\": 1}"))
        assertEquals("source.json", EditorLanguageDetector.detect("[false, true]"))
        assertEquals("source.json", EditorLanguageDetector.detect("[-1.2e+3]"))
    }

    @Test
    fun ambiguousContentUsesCallerHintAndSamplingIsBounded() {
        assertEquals("text.html.markdown", EditorLanguageDetector.detect("正文", "text.html.markdown"))
        assertEquals("source.js", EditorLanguageDetector.detect(""))
        assertEquals("source.js", EditorLanguageDetector.detect("x".repeat(100_000) + "\n# 标题"))
    }
}
