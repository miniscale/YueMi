package io.legado.app.ui.code

/**
 * 默认语法的保守识别器。只采样开头，避免打开长脚本时反复扫描全文；
 * 书源脚本字段优先于内容，无法确定时保留调用方提示。
 */
object EditorLanguageDetector {
    const val JAVASCRIPT = "source.js"
    const val JSON = "source.json"
    const val HTML = "text.html.basic"
    const val MARKDOWN = "text.html.markdown"
    private const val SAMPLE_LENGTH = 16_384
    private val scriptFields = setOf(
        "mainJs", "jsLib", "loginCheckJs", "coverDecodeJs", "preUpdateJs",
        "formatJs", "webJs", "callBackJs", "imageDecode", "payAction"
    )
    private val htmlStart = Regex("""^(?:<!doctype\s+html\b|<!--|</?(?:html|head|body|div|span|p|a|img|section|article|main|style|script|table|ul|ol|li|h[1-6]|br|input|form)\b[^>]*>)""", RegexOption.IGNORE_CASE)
    private val markdownLine = Regex("""(?m)^(?:#{1,6}\s+\S|```|~~~|>\s+\S|[-*+]\s+\S|\d+\.\s+\S)""")

    // 只判断 JSON 容器的起始结构，允许编辑中的内容不完整；不扫描或解析全文。
    private val jsonStart = Regex("""^(?:\{\s*(?:\}|"(?:[^"\\]|\\.)*+"\s*:)|\[\s*(?:\]|\{|\[|"|(?:true|false|null|-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)\s*(?:,|\])))""")

    fun isScriptField(fieldKey: String?): Boolean = fieldKey in scriptFields

    fun detect(
        text: CharSequence,
        hint: String = JAVASCRIPT,
        fieldKey: String? = null,
        forceJavaScript: Boolean = false
    ): String {
        if (forceJavaScript || fieldKey in scriptFields) return JAVASCRIPT
        val sample = text.take(SAMPLE_LENGTH).toString().trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (sample.startsWith("@js:", true) || sample.startsWith("<js>", true) ||
            sample.startsWith("@webjs:", true)
        ) return JAVASCRIPT
        if (jsonStart.containsMatchIn(sample)) return JSON
        if (htmlStart.containsMatchIn(sample)) return HTML
        // JS 中的注释/字符串也可能含 Markdown，明确的脚本开头优先。
        if (Regex("""^(?:(?:const|let|var|function|class|return|import|export)\b|//|/\*)""").containsMatchIn(sample)) {
            return JAVASCRIPT
        }
        if (markdownLine.containsMatchIn(sample)) return MARKDOWN
        return hint.takeIf { it == JAVASCRIPT || it == JSON || it == HTML || it == MARKDOWN } ?: JAVASCRIPT
    }
}
