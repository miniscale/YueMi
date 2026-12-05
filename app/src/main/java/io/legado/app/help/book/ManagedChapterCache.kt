package io.legado.app.help.book

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * 换源缓存的不可变正文存储。
 *
 * 固定 entry 目录的 mkdir 成功者才有写权限，关闭并校验 payload/record 后最后创建 commit。
 * 不依赖外存硬链接或无覆盖 rename，也不写传统正文目标。此处只解析托管缓存；调用者必须先
 * 执行传统当前/历史缓存优先级，并把普通文件写入、删除和快照复制放进同一个 [withLock]。
 *
 * 同步门只协调本进程合作调用者，不承诺阻止脚本直接修改 File，也不承诺掉电持久性。
 * 所有 IO 由调用方安排在 IO 线程；此对象不启动线程、协程或服务。
 */
internal object ManagedChapterCache {
    const val DIRECTORY_NAME = ".source-change-v1"
    private const val ENTRY_SUFFIX = ".entry"
    private const val MAGIC = 0x4c4d4301
    private const val VERSION = 1
    private const val MAX_STRING_BYTES = 1024 * 1024
    private const val MAX_RECORD_BYTES = 4L * MAX_STRING_BYTES + 1024
    private val gate = Any()
    private val revisions = HashMap<String, Long>()
    private var allRevision = 0L

    enum class Kind(val directory: String) { TEXT("text"), IMAGE("images") }

    /** bookJson 由集成者提供书籍身份快照，不在存储层依赖 Room 或反射序列化。 */
    data class Metadata(
        val chapterUrl: String = "",
        val index: Int = 0,
        val title: String = "",
        val bookJson: String = "",
    )

    /** file 是已经关闭、完整校验的只读 payload；nrPresent 包含当前显式覆盖。 */
    data class Entry(
        val kind: Kind,
        val logicalName: String,
        val file: File,
        val token: String,
        val metadata: Metadata,
        val nrPresent: Boolean,
    )

    data class Generation internal constructor(
        internal val path: String,
        internal val revision: Long,
        internal val allRevision: Long,
    )

    private data class Record(
        val kind: Kind,
        val logicalName: String,
        val token: String,
        val metadata: Metadata,
        val length: Long,
        val digest: String,
        val nrPresent: Boolean,
    )

    /**
     * 统一可重入门，避免跨书复制的反向锁序死锁。
     * 调用方在短文件操作或完整快照复制期间持有；禁止在门内执行网络请求。
     */
    fun <T> withLock(block: () -> T): T = synchronized(gate) { block() }

    /** 在异步任务启动时捕获；不要等到删除之后才为旧任务重新获取票据。 */
    fun generation(bookDir: File): Generation = withLock {
        val path = bookDir.canonicalPath
        Generation(path, revisions[path] ?: 0L, allRevision)
    }

    /** 撤销尚未提交的工作；实际文件删除由对应删除入口执行。 */
    fun invalidate(bookDir: File) = withLock {
        val path = bookDir.canonicalPath
        revisions[path] = (revisions[path] ?: 0L) + 1L
    }

    private fun current(bookDir: File, expected: Generation): Boolean =
        expected.path == bookDir.canonicalPath && expected.allRevision == allRevision &&
            expected.revision == (revisions[expected.path] ?: 0L)

    /** 固定占位位置，供集成测试/冲突诊断使用；只计算路径，不创建目录。 */
    fun entryDirectory(bookDir: File, kind: Kind, logicalName: String): File {
        checkName(kind, logicalName)
        return child(child(child(bookDir, DIRECTORY_NAME), kind.directory), logicalName + ENTRY_SUFFIX)
    }

    /**
     * 复制并发布一个缓存；已有传统目标、已有 reservation 或旧代际返回 null，其余失败抛 IOException。
     * 只清理本次 mkdir 认领且未提交的目录，清理失败作为原异常的 suppressed 保留。
     */
    fun publish(
        bookDir: File,
        kind: Kind,
        logicalName: String,
        source: File,
        metadata: Metadata = Metadata(),
        nrPresent: Boolean = false,
        expectedGeneration: Generation = generation(bookDir),
    ): Entry? = withLock {
        checkName(kind, logicalName)
        if (!current(bookDir, expectedGeneration)) return@withLock null
        val target = legacyTarget(bookDir, kind, logicalName)
        if (target.exists()) {
            if (kind == Kind.IMAGE && !target.isFile) throw IOException("图片缓存目标不是文件: $target")
            return@withLock null
        }
        if (!source.isFile) throw IOException("旧缓存不是文件: $source")
        if (kind == Kind.IMAGE) {
            val imageParent = target.parentFile!!
            if (imageParent.exists() && !imageParent.isDirectory) {
                throw IOException("图片缓存路径不是目录: $imageParent")
            }
        }
        if (kind == Kind.TEXT && nrPresent) {
            val legacyNr = nrFile(bookDir, logicalName)
            if (legacyNr.exists() && !legacyNr.isFile) throw IOException("章节标记目标不是文件: $legacyNr")
        }
        val entryDir = entryDirectory(bookDir, kind, logicalName)
        ensureDirectory(entryDir.parentFile!!)
        if (!entryDir.mkdir()) {
            if (entryDir.exists()) return@withLock null
            throw IOException("无法认领缓存目录: $entryDir")
        }
        var committed = false
        var primary: Throwable? = null
        try {
            val token = UUID.randomUUID().toString()
            val owner = child(entryDir, token)
            if (!owner.mkdir()) throw IOException("无法创建缓存所有者目录: $owner")
            val payload = child(owner, "payload")
            source.copyTo(payload, overwrite = false)
            val record = Record(kind, logicalName, token, metadata, payload.length(), digest(payload), nrPresent)
            writeRecord(child(owner, "record"), record)
            if (readRecord(child(owner, "record")) != record || payload.length() != record.length ||
                digest(payload) != record.digest
            ) {
                throw IOException("缓存完成记录校验失败: $entryDir")
            }
            if (!current(bookDir, expectedGeneration) || target.exists()) return@withLock null
            if (!child(owner, "commit").mkdir()) throw IOException("无法提交缓存: $entryDir")
            committed = true
            read(bookDir, kind, logicalName) ?: throw IOException("提交后缓存不可读: $entryDir")
        } catch (error: Throwable) {
            primary = error
            throw error
        } finally {
            if (!committed) {
                try {
                    deleteTree(entryDir)
                } catch (cleanup: Throwable) {
                    if (primary != null) primary.addSuppressed(cleanup) else throw cleanup
                }
            }
        }
    }

    /** 不完整或不合法的完成态返回 null，不创建目录，也不自动修复占位冲突。 */
    fun read(bookDir: File, kind: Kind, logicalName: String): Entry? = withLock {
        checkName(kind, logicalName)
        try {
            val dir = entryDirectory(bookDir, kind, logicalName)
            if (!dir.isDirectory) return@withLock null
            val owners = dir.listFiles() ?: return@withLock null
            if (owners.size != 1) return@withLock null
            val owner = child(dir, owners.single().name)
            if (!owner.isDirectory) return@withLock null
            val commit = child(owner, "commit")
            if (!emptyDirectory(commit)) return@withLock null
            val record = readRecord(child(owner, "record")) ?: return@withLock null
            if (record.kind != kind || record.logicalName != logicalName || record.token != owner.name) {
                return@withLock null
            }
            val payload = child(owner, "payload")
            if (!payload.isFile || payload.length() != record.length || digest(payload) != record.digest) {
                return@withLock null
            }
            val entry = Entry(kind, logicalName, payload, record.token, record.metadata, record.nrPresent)
            entry.copy(nrPresent = effectiveNr(bookDir, entry))
        } catch (_: IOException) {
            null
        }
    }

    /** 返回完整托管条目，按逻辑名排序；没有完整正文时返回空集合。 */
    fun entries(bookDir: File, kind: Kind? = null): List<Entry> = withLock {
        val kinds = if (kind == null) Kind.entries else listOf(kind)
        kinds.flatMap { selected ->
            val dir = child(child(bookDir, DIRECTORY_NAME), selected.directory)
            val files = dir.listFiles().orEmpty()
            files.sortedBy { it.name }.mapNotNull { file ->
                if (!file.name.endsWith(ENTRY_SUFFIX)) return@mapNotNull null
                val name = file.name.removeSuffix(ENTRY_SUFFIX)
                if (!validName(selected, name)) return@mapNotNull null
                read(bookDir, selected, name)
            }
        }
    }

    /** 当前名、显式历史名、同 URL 的提交时名字依次查找；传统缓存优先级在调用者处理。 */
    fun findText(
        bookDir: File,
        currentName: String,
        chapterUrl: String,
        historicalNames: List<String> = emptyList(),
    ): Entry? = withLock {
        val candidates = (listOf(currentName) + historicalNames).distinct()
        candidates.forEach { name ->
            val entry = read(bookDir, Kind.TEXT, name)
            if (entry != null && (chapterUrl.isEmpty() || entry.metadata.chapterUrl.isEmpty() ||
                    entry.metadata.chapterUrl == chapterUrl)
            ) return@withLock entry
        }
        if (chapterUrl.isEmpty()) return@withLock null
        entries(bookDir, Kind.TEXT).firstOrNull { it.metadata.chapterUrl == chapterUrl }
    }

    /**
     * 托管正文的标题开关：显式记录优先于传统已有 nr，再优先于提交时 nr。
     * 每个 override 单独完成后才可读，未完成的新记录不遮住上一份完成记录。
     */
    fun effectiveNr(bookDir: File, entry: Entry): Boolean = withLock {
        if (entry.kind != Kind.TEXT) return@withLock false
        val owner = entry.file.parentFile ?: throw IOException("缓存没有所有者目录")
        val overrides = child(owner, "nr-overrides")
        if (overrides.exists() && !overrides.isDirectory) throw IOException("标题开关目录损坏: $overrides")
        val latest = overrides.listFiles().orEmpty()
            .mapNotNull { file -> file.name.toLongOrNull()?.let { it to file } }
            .sortedByDescending { it.first }
            .firstOrNull { (_, file) -> emptyDirectory(child(file, "commit")) }
            ?.second
        if (latest != null) {
            val value = child(latest, "value")
            if (!value.isFile || value.length() != 1L) throw IOException("标题开关记录损坏: $latest")
            return@withLock when (value.readText()) {
                "1" -> true
                "0" -> false
                else -> throw IOException("标题开关记录损坏: $latest")
            }
        }
        nrFile(bookDir, entry.logicalName).isFile || entry.nrPresent
    }

    /**
     * 只修改选中托管正文的开关；传统正文的 nr 仍由原 BookHelp 入口处理。
     * 正文已失效或开关写入失败时抛 IOException，不能把未持久化的设置报告成成功。
     */
    fun setRemoveSameTitle(
        bookDir: File,
        logicalName: String,
        removeSameTitle: Boolean,
        chapterUrl: String = "",
    ) = withLock {
        val entry = findText(bookDir, logicalName, chapterUrl)
            ?: throw IOException("未找到可用托管正文: $logicalName")
        val overrides = child(entry.file.parentFile!!, "nr-overrides")
        ensureDirectory(overrides)
        val updates = overrides.listFiles() ?: throw IOException("无法枚举标题开关: $overrides")
        val last = updates.mapNotNull { it.name.toLongOrNull() }.maxOrNull() ?: 0L
        if (last == Long.MAX_VALUE) throw IOException("标题开关序号耗尽: $overrides")
        val update = child(overrides, (last + 1L).toString())
        if (!update.mkdir()) throw IOException("无法创建标题开关: $update")
        val value = child(update, "value")
        val encoded = if (removeSameTitle) "0" else "1"
        value.writeText(encoded)
        if (value.length() != 1L || value.readText() != encoded) throw IOException("标题开关写入校验失败: $update")
        if (!child(update, "commit").mkdir()) throw IOException("无法提交标题开关: $update")
        if (effectiveNr(bookDir, entry) == removeSameTitle) throw IOException("标题开关提交后校验失败: $update")
    }

    /** 删除同章当前/历史传统与托管缓存，先撤销已经捕获的旧发布票据。 */
    fun deleteChapter(bookDir: File, names: Set<String>, chapterUrl: String = "") = withLock {
        names.forEach { checkName(Kind.TEXT, it) }
        invalidate(bookDir)
        val managed = entries(bookDir, Kind.TEXT).filter {
            it.logicalName in names || (chapterUrl.isNotEmpty() && it.metadata.chapterUrl == chapterUrl)
        }
        val allNames = names + managed.map { it.logicalName }
        allNames.forEach { name ->
            deleteTree(entryDirectory(bookDir, Kind.TEXT, name))
            deleteTree(legacyTarget(bookDir, Kind.TEXT, name))
            deleteTree(nrFile(bookDir, name))
        }
    }

    /** 坏图删除也撤销旧发布，避免删 payload 却残留可见完成记录。 */
    fun deleteImage(bookDir: File, logicalName: String) = withLock {
        invalidate(bookDir)
        deleteTree(entryDirectory(bookDir, Kind.IMAGE, logicalName))
        deleteTree(legacyTarget(bookDir, Kind.IMAGE, logicalName))
    }

    /** 删除整书（含传统缓存）；调用者先停止下载、释放媒体，再在门内失效清单。 */
    fun deleteBook(bookDir: File) = withLock {
        invalidate(bookDir)
        deleteTree(bookDir)
    }

    /** 删除全部缓存，同时撤销尚未创建目录的任务票据。 */
    fun clearAll(cacheRoot: File) = withLock {
        allRevision++
        revisions.clear()
        deleteTree(cacheRoot)
    }

    private fun legacyTarget(bookDir: File, kind: Kind, name: String): File =
        if (kind == Kind.TEXT) child(bookDir, name) else child(child(bookDir, "images"), name)

    private fun nrFile(bookDir: File, name: String): File = child(bookDir, name.substringBeforeLast('.') + ".nr")

    private fun validName(kind: Kind, name: String): Boolean = name.isNotBlank() && name != "." && name != ".." &&
        name.length <= 240 && name.none { it == '/' || it == '\\' || it == ':' || it == '\u0000' } &&
        (kind != Kind.TEXT || name.endsWith(".nb"))

    private fun checkName(kind: Kind, name: String) {
        require(validName(kind, name)) { "非法缓存逻辑名: $name" }
    }

    private fun child(parent: File, name: String): File {
        val root = parent.canonicalFile
        val file = File(root, name)
        if (file.canonicalFile != file.absoluteFile) throw IOException("缓存路径发生重定向: $file")
        return file
    }

    private fun ensureDirectory(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("无法创建缓存目录: $dir")
    }

    private fun emptyDirectory(dir: File): Boolean = dir.isDirectory && dir.list()?.isEmpty() == true

    private fun deleteTree(file: File) {
        if (file.exists() && (!file.deleteRecursively() || file.exists())) throw IOException("无法删除缓存: $file")
    }

    private fun digest(file: File): String {
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) sha.update(buffer, 0, count)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) }
    }

    private fun writeRecord(file: File, record: Record) {
        DataOutputStream(file.outputStream().buffered()).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(VERSION)
            output.writeInt(record.kind.ordinal)
            output.writeString(record.logicalName)
            output.writeString(record.token)
            output.writeString(record.metadata.chapterUrl)
            output.writeInt(record.metadata.index)
            output.writeString(record.metadata.title)
            output.writeString(record.metadata.bookJson)
            output.writeLong(record.length)
            output.writeString(record.digest)
            output.writeInt(if (record.nrPresent) 1 else 0)
        }
    }

    private fun readRecord(file: File): Record? {
        if (!file.isFile || file.length() > MAX_RECORD_BYTES) return null
        return DataInputStream(file.inputStream().buffered()).use { input ->
            if (input.readInt() != MAGIC || input.readInt() != VERSION) return@use null
            val kind = Kind.entries.getOrNull(input.readInt()) ?: return@use null
            val name = input.readString()
            val token = input.readString()
            val metadata = Metadata(input.readString(), input.readInt(), input.readString(), input.readString())
            val length = input.readLong()
            val digest = input.readString()
            val flag = input.readInt()
            if (length < 0 || digest.length != 64 || flag !in 0..1 || input.read() != -1) return@use null
            Record(kind, name, token, metadata, length, digest, flag == 1)
        }
    }

    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_STRING_BYTES) throw IOException("缓存记录字段过大")
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        if (size < 0 || size > MAX_STRING_BYTES) throw IOException("缓存记录字段长度非法")
        val bytes = ByteArray(size)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }
}
