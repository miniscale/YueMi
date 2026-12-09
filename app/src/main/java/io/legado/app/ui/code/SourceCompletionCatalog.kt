package io.legado.app.ui.code

/** 书源编辑器的小型 API 目录，签名对应 AnalyzeRule、JsExtensions、BaseSource 和 Book。 */
object SourceCompletionCatalog {
    data class Match(val name: String, val description: String, val replaceLength: Int)

    private val members = mapOf(
        "java" to listOf(
            "ajax" to "ajax(url)：请求并返回文本",
            "getString" to "getString(ruleStr, mContent, isUrl)：解析规则",
            "getStringList" to "getStringList(rule, mContent, isUrl)：解析列表",
            "get" to "get(key)：读取规则变量",
            "put" to "put(key, value)：保存规则变量"
        ),
        "source" to listOf(
            "getVariable" to "getVariable()：读取书源变量",
            "putVariable" to "putVariable(variable)：保存书源变量"
        ),
        "book" to listOf(
            "name" to "书名", "author" to "作者", "bookUrl" to "书籍地址",
            "tocUrl" to "目录地址", "coverUrl" to "封面地址"
        )
    )
    private val receiverPattern = Regex("""(?:^|[^\w$.'"`])(java|source|book)\.([\w$]*)$""")

    /** 仅替换光标前的成员名前缀，接收者保留；只检查当前行的有限窗口。 */
    fun complete(beforeCursor: String): List<Match> {
        val input = beforeCursor.takeLast(512)
        // 保守跳过尚未闭合的字符串与行注释，避免把字符串内容当 API。
        var quote: Char? = null
        var escaped = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (quote != null) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote) quote = null
            } else {
                if (c == '/' && input.getOrNull(i + 1) == '/') return emptyList()
                if (c == '\'' || c == '"' || c == '`') quote = c
            }
            i++
        }
        if (quote != null) return emptyList()
        val match = receiverPattern.find(input) ?: return emptyList()
        val receiver = match.groupValues[1]
        val prefix = match.groupValues[2]
        return members[receiver].orEmpty().filter { it.first.startsWith(prefix) }
            .map { Match(it.first, it.second, prefix.length) }
    }
}
