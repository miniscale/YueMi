package io.legado.app.help.config

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * 摘录模板包的有界解压与独占目录发布核心。
 * 所有条目（包括目录携带的数据）按实际展开量计费；失败仅清理调用方认领的目录。
 */
internal object ShareNoteTemplateZipImporter {
    const val MAX_ENTRY_BYTES = 64L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 256L * 1024 * 1024
    const val MAX_ENTRIES = 1024
    const val MAX_HTML_BYTES = 1024L * 1024

    /** 用 mkdir 原子认领暂存目录，不接管任何已存在的路径。 */
    fun createWorkDirectory(parent: File): File {
        check(parent.isDirectory || parent.mkdirs()) { "无法创建模板暂存目录" }
        while (true) {
            val directory = File(parent, "import_${UUID.randomUUID()}")
            if (directory.mkdir()) return directory
            check(directory.exists()) { "无法创建模板暂存目录" }
        }
    }

    /** 在解析器分配内存之前限制 HTML 的实际读取量。 */
    fun readHtml(file: File): String = file.inputStream().use {
        String(ThemeImportBudget.read(it, MAX_HTML_BYTES), Charsets.UTF_8)
    }

    /** 只写入本次认领的目标，复制或最终写入失败时回收本次半成品。 */
    fun publish(parent: File, baseName: String, write: (File) -> Unit): File {
        require(baseName.isNotBlank() && baseName != "." && baseName != ".." &&
            '/' !in baseName && '\\' !in baseName) { "模板目录名无效" }
        var index = 0
        val target: File
        while (true) {
            val candidate = File(parent, if (index == 0) baseName else "${baseName}_$index")
            if (candidate.mkdir()) {
                target = candidate
                break
            }
            check(candidate.exists()) { "无法创建模板目录" }
            index++
        }
        try {
            write(target)
            return target
        } catch (failure: Throwable) {
            target.deleteRecursively()
            throw failure
        }
    }

    /** destination 必须是调用方通过 createWorkDirectory 独占创建的空目录。 */
    fun extract(input: InputStream, destination: File): List<File> {
        val root = destination.canonicalFile
        val prefix = root.path + File.separator
        val output = mutableListOf<File>()
        var count = 0
        var total = 0L
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= MAX_ENTRIES) { "模板包条目数量超限" }
                    val file = File(root, entry.name).canonicalFile
                    require(file.path.startsWith(prefix)) { "压缩文件只能解压到指定路径" }
                    if (entry.isDirectory) {
                        check(file.isDirectory || file.mkdirs()) { "无法创建模板资源目录" }
                    } else {
                        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
                        require(!file.exists()) { "模板包包含重复条目" }
                    }
                    var entryBytes = 0L
                    val out = if (entry.isDirectory) null else FileOutputStream(file)
                    try {
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            entryBytes += n
                            total += n
                            require(entryBytes <= MAX_ENTRY_BYTES) { "模板包单条目展开超限" }
                            require(total <= MAX_TOTAL_BYTES) { "模板包总展开量超限" }
                            out?.write(buffer, 0, n)
                        }
                    } finally {
                        out?.close()
                    }
                    if (!entry.isDirectory) output += file
                }
            }
            return output
        } catch (failure: Throwable) {
            destination.deleteRecursively()
            throw failure
        }
    }
}
