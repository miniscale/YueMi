package io.legado.app.ui.code

import com.script.ScriptException
import com.script.rhino.RhinoScriptEngine

/** 只编译而不执行脚本；混合规则仅检查显式 JS 片段，并映射回原文行列。 */
object EditorScriptDiagnostics {
    data class Problem(val line: Int, val column: Int, val message: String)
    private data class Fragment(val text: String, val offset: Int)
    private val blocks = Regex("""<js>([\s\S]*?)</js>""", RegexOption.IGNORE_CASE)

    fun check(text: String, wholeScript: Boolean): List<Problem> {
        if (!wholeScript) {
            val openingCount = Regex("<js>", RegexOption.IGNORE_CASE).findAll(text).count()
            if (openingCount > blocks.findAll(text).count()) {
                val index = text.lastIndexOf("<js>", ignoreCase = true)
                val prefix = text.substring(0, index)
                return listOf(Problem(
                    prefix.count { it == '\n' },
                    index - (prefix.lastIndexOf('\n') + 1),
                    "JS 片段缺少 </js> 结束标记"
                ))
            }
        }
        val fragments = if (wholeScript) listOf(Fragment(text, 0)) else {
            val embedded = blocks.findAll(text).map {
                Fragment(it.groupValues[1], it.range.first + 4)
            }.toList()
            if (embedded.isNotEmpty()) embedded else {
                val marker = text.indexOf("@js:", ignoreCase = true)
                if (marker >= 0) listOf(Fragment(text.substring(marker + 4), marker + 4)) else emptyList()
            }
        }
        return fragments.mapNotNull { fragment ->
            try {
                RhinoScriptEngine.compile(fragment.text)
                null
            } catch (error: ScriptException) {
                // 没有行号的编译环境异常交给调用方报告，不能伪装为语法错误。
                if (error.lineNumber < 1) throw error
                val prefix = text.substring(0, fragment.offset)
                val baseLine = prefix.count { it == '\n' }
                val baseColumn = prefix.length - (prefix.lastIndexOf('\n') + 1)
                Problem(
                    baseLine + error.lineNumber - 1,
                    (error.columnNumber - 1).coerceAtLeast(0) + if (error.lineNumber == 1) baseColumn else 0,
                    error.message
                )
            }
        }
    }
}
