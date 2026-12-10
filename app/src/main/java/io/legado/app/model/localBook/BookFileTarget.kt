package io.legado.app.model.localBook

import java.io.File

/**
 * 约束书籍上传为单文件名，并检查文件系统目标的实际目录归属。
 * SAF 仅复用文件名校验，文档查找与覆盖仍交由 DocumentFile 处理。
 */
internal object BookFileTarget {
    /** 校验原始名称，不截断或改写；非法名称抛出 IllegalArgumentException。 */
    fun validate(fileName: String) {
        require(fileName.isNotBlank()) { "fileName 不能为空" }
        require(fileName != "." && fileName != "..") { "fileName 必须是单文件名" }
        require('/' !in fileName && '\\' !in fileName) { "fileName 必须是单文件名" }
        require(fileName.none(Char::isISOControl)) { "fileName 不能包含控制字符" }
        require(!File(fileName).isAbsolute && !Regex("^[A-Za-z]:").containsMatchIn(fileName)) {
            "fileName 必须是单文件名"
        }
    }

    /** 在打开输出流前解析目标；实际父目录不属于配置目录时抛出 SecurityException。 */
    fun resolve(root: File, fileName: String): File {
        validate(fileName)

        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, fileName)
        requireChild(canonicalRoot, target)
        return target
    }

    /** 比较完整父目录，避免把同名前缀的相邻目录误判为目录内目标。 */
    internal fun requireChild(canonicalRoot: File, target: File) {
        if (target.canonicalFile.parentFile != canonicalRoot) {
            throw SecurityException("书籍文件路径超出保存目录")
        }
    }
}
