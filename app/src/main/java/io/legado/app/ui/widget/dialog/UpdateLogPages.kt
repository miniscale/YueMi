package io.legado.app.ui.widget.dialog

/** 更新日志按日期分组分页，只解析当前页，避免历史记录参与首屏排版。 */
internal object UpdateLogPages {
    data class Page(val text: String, val startLine: Int)

    private val dateHeading = Regex("\\*\\*\\d{4}/\\d{1,2}/\\d{1,2}\\*\\*")

    /** 保留原文与行号；日期组和代码围栏不截断，无日期时退回段落边界。 */
    fun split(content: String, targetSize: Int = 6000): List<Page> {
        require(targetSize > 0)
        val dates = ArrayList<Pair<Int, Int>>()
        val paragraphs = ArrayList<Pair<Int, Int>>()
        var lineNumber = 1
        var offset = 0
        var fence: Char? = null
        var fenceLength = 0
        while (offset < content.length) {
            val newline = content.indexOf('\n', offset)
            val end = if (newline < 0) content.length else newline + 1
            val line = content.substring(offset, end).trim()
            if (fence == null && dateHeading.matches(line)) {
                dates.add(offset to lineNumber)
            }
            val marker = line.firstOrNull()
            if (marker == '`' || marker == '~') {
                val count = line.takeWhile { it == marker }.length
                if (count >= 3) {
                    if (fence == null) {
                        fence = marker
                        fenceLength = count
                    } else if (fence == marker && count >= fenceLength && line.drop(count).isBlank()) {
                        fence = null
                    }
                }
            }
            if (newline >= 0) lineNumber++
            if (fence == null && line.isBlank()) paragraphs.add(end to lineNumber)
            offset = end
        }
        val boundaries = if (dates.isNotEmpty()) {
            dates.drop(1) + (content.length to (lineNumber + if (content.endsWith('\n')) 0 else 1))
        } else {
            paragraphs
        }
        val pages = ArrayList<Page>()
        var start = 0
        var startLine = 1
        for ((end, nextLine) in boundaries) {
            if (end - start >= targetSize) {
                pages.add(Page(content.substring(start, end), startLine))
                start = end
                startLine = nextLine
            }
        }
        if (start < content.length || pages.isEmpty()) {
            pages.add(Page(content.substring(start), startLine))
        }
        return pages
    }
}
