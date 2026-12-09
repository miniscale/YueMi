package io.legado.app.ui.code

/** 混合规则仅改写显式脚本片段，选择器、分隔符和外部空白逐字保留。 */
object EditorCodeFormatter {
    private val blocks = Regex("""<js>([\s\S]*?)</js>""", RegexOption.IGNORE_CASE)
    private val marker = Regex("@(?:web)?js:", RegexOption.IGNORE_CASE)

    suspend fun formatJavaScript(
        text: String,
        wholeScript: Boolean,
        format: suspend (String) -> String
    ): String {
        if (wholeScript) return format(text)
        val matches = blocks.findAll(text).toList()
        require(Regex("<js>", RegexOption.IGNORE_CASE).findAll(text).count() == matches.size) {
            "JS 片段缺少 </js> 结束标记"
        }
        if (matches.isNotEmpty()) {
            val result = StringBuilder()
            var start = 0
            for (match in matches) {
                result.append(text, start, match.range.first + 4)
                result.append('\n').append(format(match.groupValues[1])).append('\n')
                result.append(text, match.range.last - 4, match.range.last + 1)
                start = match.range.last + 1
            }
            result.append(text, start, text.length)
            return result.toString()
        }
        val match = marker.find(text) ?: return text
        val start = match.range.last + 1
        return text.substring(0, start) + "\n" + format(text.substring(start))
    }
}
