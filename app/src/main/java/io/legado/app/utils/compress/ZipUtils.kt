package io.legado.app.utils.compress

import android.annotation.SuppressLint
import io.legado.app.utils.DebugLog
import io.legado.app.utils.compress.ZipUtils.zipFile
import io.legado.app.utils.printOnDebug
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * ZIP 文件、条目和字节数组的压缩及解压工具，并提供 GZIP 字节流辅助方法。
 * 路径集合的 suspend 重载切换到 Dispatchers.IO，其他重载在调用线程执行。
 */
@SuppressLint("ObsoleteSdkInt")
@Suppress("unused", "MemberVisibilityCanBePrivate")
object ZipUtils {

    /**
     * 将数据写入 GZIP 流后返回当时的输出字节快照。
     * 快照发生在流关闭之前，此时尚未显式完成 GZIP 尾部，调用方不能假定结果为完整归档。
     */
    fun gzipByteArray(byteArray: ByteArray): ByteArray {
        val byteOut = ByteArrayOutputStream()
        val zip = GZIPOutputStream(byteOut)
        return zip.use {
            it.write(byteArray)
            byteOut.use {
                byteOut.toByteArray()
            }
        }
    }

    /** 创建只含一个 [fileName] 条目的完整 ZIP 字节数组。 */
    fun zipByteArray(byteArray: ByteArray, fileName: String): ByteArray {
        val byteOut = ByteArrayOutputStream()
        val zipOutputStream = ZipOutputStream(byteOut)
        zipOutputStream.putNextEntry(ZipEntry(fileName))
        zipOutputStream.write(byteArray)
        zipOutputStream.closeEntry()
        zipOutputStream.finish()
        return zipOutputStream.use {
            byteOut.use {
                byteOut.toByteArray()
            }
        }
    }

    /**
     * 将多个源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFiles    源文件或目录集合。
     * @param zipFilePath ZIP 文件路径。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    suspend fun zipFiles(
        srcFiles: Collection<String>,
        zipFilePath: String
    ): Boolean {
        return zipFiles(srcFiles, zipFilePath, null)
    }

    /**
     * 将多个源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFilePaths 源文件或目录的路径集合。
     * @param zipFilePath  ZIP 文件路径。
     * @param comment      写入各条目的注释。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    suspend fun zipFiles(
        srcFilePaths: Collection<String>?,
        zipFilePath: String?,
        comment: String?
    ): Boolean = withContext(IO) {
        if (srcFilePaths == null || zipFilePath == null) return@withContext false
        ZipOutputStream(FileOutputStream(zipFilePath)).use {
            for (srcFile in srcFilePaths) {
                if (!zipFile(getFileByPath(srcFile)!!, "", it, comment))
                    return@withContext false
            }
            return@withContext true
        }
    }

    /**
     * 将多个源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFiles 源文件或目录集合。
     * @param zipFile  ZIP 文件。
     * @param comment  写入各条目的注释。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    @JvmOverloads
    fun zipFiles(
        srcFiles: Collection<File>?,
        zipFile: File?,
        comment: String? = null
    ): Boolean {
        if (srcFiles == null || zipFile == null) return false
        ZipOutputStream(FileOutputStream(zipFile)).use {
            for (srcFile in srcFiles) {
                if (!zipFile(srcFile, "", it, comment)) return false
            }
            return true
        }
    }

    /**
     * 将源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFilePath 源文件或目录路径。
     * @param zipFilePath ZIP 文件路径。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun zipFile(
        srcFilePath: String,
        zipFilePath: String
    ): Boolean {
        return zipFile(getFileByPath(srcFilePath), getFileByPath(zipFilePath), null)
    }

    /**
     * 将源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFilePath 源文件或目录路径。
     * @param zipFilePath ZIP 文件路径。
     * @param comment     写入各条目的注释。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun zipFile(
        srcFilePath: String,
        zipFilePath: String,
        comment: String
    ): Boolean {
        return zipFile(getFileByPath(srcFilePath), getFileByPath(zipFilePath), comment)
    }

    /**
     * 将源文件或目录压缩为 ZIP；不存在的源会被跳过。
     *
     * @param srcFile 源文件或目录。
     * @param zipFile ZIP 文件。
     * @param comment 写入各条目的注释。
     * @return 压缩流程的布尔结果；true 不保证每个源都存在，异常仍可能向外传播
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    @JvmOverloads
    fun zipFile(
        srcFile: File?,
        zipFile: File?,
        comment: String? = null
    ): Boolean {
        if (srcFile == null || zipFile == null) return false
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            return zipFile(srcFile, "", zos, comment)
        }
    }

    @Throws(IOException::class)
    private fun zipFile(
        srcFile: File,
        rootPath: String,
        zos: ZipOutputStream,
        comment: String?
    ): Boolean {
        var rootPath1 = rootPath
        if (!srcFile.exists()) return true
        rootPath1 = rootPath1 + (if (isSpace(rootPath1)) "" else File.separator) + srcFile.name
        if (srcFile.isDirectory) {
            val fileList = srcFile.listFiles()
            if (fileList == null || fileList.isEmpty()) {
                val entry = ZipEntry("$rootPath1/")
                entry.comment = comment
                zos.putNextEntry(entry)
                zos.closeEntry()
            } else {
                for (file in fileList) {
                    if (!zipFile(file, rootPath1, zos, comment)) return false
                }
            }
        } else {
            BufferedInputStream(FileInputStream(srcFile)).use {
                val entry = ZipEntry(rootPath1)
                entry.comment = comment
                zos.putNextEntry(entry)
                it.copyTo(zos)
                zos.closeEntry()
            }
        }
        return true
    }

    /** 解压文件到 [path]；筛选、返回值和路径校验语义同输入流重载。 */
    @Throws(SecurityException::class)
    fun unZipToPath(file: File, path: String, filter: ((String) -> Boolean)? = null): List<File> {
        return FileInputStream(file).use {
            unZipToPath(it, path, filter)
        }
    }

    /** 解压文件到 [dir]；筛选、返回值和路径校验语义同输入流重载。 */
    @Throws(SecurityException::class)
    fun unZipToPath(file: File, dir: File, filter: ((String) -> Boolean)? = null): List<File> {
        return FileInputStream(file).use {
            unZipToPath(it, dir, filter)
        }
    }

    /** 解压到 [path]，并关闭传入的输入流；详细约束见 File 目标目录重载。 */
    @Throws(SecurityException::class)
    fun unZipToPath(
        inputStream: InputStream,
        path: String,
        filter: ((String) -> Boolean)? = null
    ): List<File> {
        return ZipInputStream(inputStream).use {
            unZipToPath(it, File(path), filter)
        }
    }

    /**
     * 解压 ZIP 并关闭 [inputStream]，覆盖已存在的同名文件。
     * [filter] 仅筛选非目录条目，null 表示全部接受；目录仍可能被创建。
     * @return 实际写入的文件列表，不包含目录
     * @throws SecurityException 条目的规范路径越出目标目录；此前解压的文件不会回滚
     */
    @Throws(SecurityException::class)
    fun unZipToPath(
        inputStream: InputStream,
        dir: File,
        filter: ((String) -> Boolean)? = null
    ): List<File> {
        return ZipInputStream(inputStream).use {
            unZipToPath(it, dir, filter)
        }
    }

    @Throws(SecurityException::class)
    private fun unZipToPath(
        zipInputStream: ZipInputStream,
        dir: File,
        filter: ((String) -> Boolean)? = null
    ): List<File> {
        val files = arrayListOf<File>()
        val canonicalDir = dir.canonicalFile
        val dirPrefix = canonicalDir.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }
        var entry: ZipEntry?
        while (zipInputStream.nextEntry.also { entry = it } != null) {
            val entryName = entry!!.name
            val entryFile = File(dir, entryName)
            val canonicalEntry = entryFile.canonicalFile
            if (canonicalEntry != canonicalDir && !canonicalEntry.path.startsWith(dirPrefix)) {
                throw SecurityException("压缩文件只能解压到指定路径")
            }
            if (entry.isDirectory) {
                if (!entryFile.exists()) {
                    entryFile.mkdirs()
                }
                continue
            }
            if (entryFile.parentFile?.exists() != true) {
                entryFile.parentFile?.mkdirs()
            }
            if (filter != null && !filter.invoke(entryName)) continue
            if (!entryFile.exists()) {
                entryFile.createNewFile()
                entryFile.setReadable(true)
                entryFile.setExecutable(true)
            }
            FileOutputStream(entryFile).use {
                zipInputStream.copyTo(it)
                files.add(entryFile)
            }
        }
        return files
    }

    /**
     * 遍历 ZIP 中的非目录条目并关闭输入流，不写入磁盘。
     * 仅当 [filter] 非空且返回 true 时收集名称；filter 为 null 时返回空列表。
     */
    @Throws(SecurityException::class)
    fun getFilesName(
        inputStream: InputStream,
        filter: ((String) -> Boolean)? = null
    ): List<String> {
        return ZipInputStream(inputStream).use {
            getFilesName(it, filter)
        }
    }

    @Throws(SecurityException::class)
    private fun getFilesName(
        zipInputStream: ZipInputStream,
        filter: ((String) -> Boolean)? = null
    ): List<String> {
        val fileNames = mutableListOf<String>()
        var entry: ZipEntry?
        while (zipInputStream.nextEntry.also { entry = it } != null) {
            if (entry!!.isDirectory) {
                continue
            }
            val fileName = entry.name
            if (filter != null && filter.invoke(fileName))
                fileNames.add(fileName)
        }
        return fileNames
    }

    /**
     * 列举 ZIP 内所有条目名称（包括目录）；含 ../ 的名称仅记录日志，仍会返回。
     *
     * @param zipFilePath ZIP 文件路径。
     * @return 条目名称列表；[zipFilePath] 为空白时返回 null
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun getFilesPath(zipFilePath: String): List<String>? {
        return getFilesPath(getFileByPath(zipFilePath))
    }

    /**
     * 列举 ZIP 内所有条目名称（包括目录）；含 ../ 的名称仅记录日志，仍会返回。
     *
     * @param zipFile ZIP 文件。
     * @return 条目名称列表；[zipFile] 为 null 时返回 null
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun getFilesPath(zipFile: File?): List<String>? {
        if (zipFile == null) return null
        val paths = ArrayList<String>()
        val zip = ZipFile(zipFile)
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entryName = (entries.nextElement() as ZipEntry).name
            if (entryName.contains("../")) {
                DebugLog.e(javaClass.name, "entryName: $entryName is dangerous!")
                paths.add(entryName)
            } else {
                paths.add(entryName)
            }
        }
        zip.close()
        return paths
    }

    /**
     * 按 ZIP 条目顺序读取各条目的注释，不读取归档整体注释。
     *
     * @param zipFilePath ZIP 文件路径。
     * @return 各条目的注释列表；[zipFilePath] 为空白时返回 null
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun getComments(zipFilePath: String): List<String>? {
        return getComments(getFileByPath(zipFilePath))
    }

    /**
     * 按 ZIP 条目顺序读取各条目的注释，不读取归档整体注释。
     *
     * @param zipFile ZIP 文件。
     * @return 各条目的注释列表；[zipFile] 为 null 时返回 null
     * @throws IOException 发生 I/O 错误时向调用方传播
     */
    @Throws(IOException::class)
    fun getComments(zipFile: File?): List<String>? {
        if (zipFile == null) return null
        val comments = ArrayList<String>()
        val zip = ZipFile(zipFile)
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val entry = entries.nextElement() as ZipEntry
            comments.add(entry.comment)
        }
        zip.close()
        return comments
    }

    private fun createOrExistsDir(file: File?): Boolean {
        return file != null && if (file.exists()) file.isDirectory else file.mkdirs()
    }

    private fun createOrExistsFile(file: File?): Boolean {
        if (file == null) return false
        if (file.exists()) return file.isFile
        if (!createOrExistsDir(file.parentFile)) return false
        return try {
            file.createNewFile()
        } catch (e: IOException) {
            e.printOnDebug()
            false
        }
    }

    private fun getFileByPath(filePath: String): File? {
        return if (isSpace(filePath)) null else File(filePath)
    }

    private fun isSpace(s: String?): Boolean {
        if (s == null) return true
        var i = 0
        val len = s.length
        while (i < len) {
            if (!Character.isWhitespace(s[i])) {
                return false
            }
            ++i
        }
        return true
    }
}