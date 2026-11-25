//Copyright (c) 2017. 章钦豪. All rights reserved.
package io.legado.app.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import splitties.init.appCtx
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable
import java.util.LinkedHashMap
import java.util.concurrent.CountDownLatch


/**
 * 按文件字节数和数量限制容量的本地缓存，支持字符串、二进制及常见对象的序列化。
 *
 * 保留以 key 哈希命名的文件格式和有效期头。已有文件在后台建立 LRU 索引，首次操作
 * 等待扫描完成；文件读写、过期删除及容量计账在同一管理器内串行执行。
 * 缓存未命中不保留索引，超限内容不写入，也不为其淘汰其他正常键。
 * 磁盘访问时间按文件合并更新，重启后恢复近似 LRU；有效期仍独立由文件头决定。
 * 删除失败时保留实际文件的计账，有限遍历淘汰候选，不无限重试；不提供跨进程文件锁。
 */
@Suppress("unused", "MemberVisibilityCanBePrivate")
class ACache private constructor(cacheDir: File, max_size: Long, max_count: Int) {

    companion object {
        const val TIME_HOUR = 60 * 60
        const val TIME_DAY = TIME_HOUR * 24
        private const val MAX_SIZE = 1000 * 1000 * 50 // 50 mb
        private const val MAX_COUNT = Integer.MAX_VALUE // 不限制存放数据的数量
        private const val ACCESS_TIME_WRITE_INTERVAL_MILLIS = 60_000L
        private val mInstanceMap = HashMap<String, ACache>()

        @JvmOverloads
        fun get(
            cacheName: String = "ACache",
            maxSize: Long = MAX_SIZE.toLong(),
            maxCount: Int = MAX_COUNT,
            cacheDir: Boolean = true
        ): ACache {
            val f =
                if (cacheDir) File(appCtx.cacheDir, cacheName) else File(appCtx.filesDir, cacheName)
            return get(f, maxSize, maxCount)
        }

        @JvmOverloads
        fun get(
            cacheDir: File,
            maxSize: Long = MAX_SIZE.toLong(),
            maxCount: Int = MAX_COUNT
        ): ACache {
            synchronized(this) {
                var manager = mInstanceMap[cacheDir.absoluteFile.toString() + myPid()]
                if (manager == null) {
                    manager = ACache(cacheDir, maxSize, maxCount)
                    mInstanceMap[cacheDir.absolutePath + myPid()] = manager
                }
                return manager
            }
        }

        private fun myPid(): String {
            return "_" + android.os.Process.myPid()
        }
    }

    private var mCache: ACacheManager? = null

    init {
        try {
            if (!cacheDir.exists() && !cacheDir.mkdirs()) {
                DebugLog.i(javaClass.name, "can't make dirs in %s" + cacheDir.absolutePath)
            }
            mCache = ACacheManager(cacheDir, max_size, max_count)
        } catch (e: Exception) {
            e.printOnDebug()
        }

    }

    // =======================================
    // ============ String数据 读写 ==============
    // =======================================

    /**
     * 保存 String数据 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的String数据
     */
    fun put(key: String, value: String) {
        val data = value.toByteArray(Charsets.UTF_8)
        mCache?.put(key, data.size.toLong()) { file -> file.writeBytes(data) }
    }

    /**
     * 保存 String数据 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的String数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: String, saveTime: Int) {
        put(key, value.toByteArray(Charsets.UTF_8), saveTime)
    }

    /**
     * 读取 String数据
     *
     * @return String 数据
     */
    fun getAsString(key: String): String? {
        val cache = mCache ?: return null
        return cache.read(key) { file ->
            try {
                val text = file.readText(Charsets.UTF_8)
                val dateInfo = Utils.dateInfo(text)
                if (dateInfo != null && System.currentTimeMillis() >= dateInfo.deadline) {
                    cache.removeFile(file)
                    null
                } else {
                    if (dateInfo == null) text else text.substring(dateInfo.contentOffset)
                }
            } catch (e: IOException) {
                e.printOnDebug()
                null
            }
        }
    }

    // =======================================
    // ========== JSONObject 数据 读写 =========
    // =======================================

    /**
     * 保存 JSONObject数据 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的JSON数据
     */
    fun put(key: String, value: JSONObject) {
        put(key, value.toString())
    }

    /**
     * 保存 JSONObject数据 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的JSONObject数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: JSONObject, saveTime: Int) {
        put(key, value.toString(), saveTime)
    }

    /**
     * 读取JSONObject数据
     *
     * @return JSONObject数据
     */
    fun getAsJSONObject(key: String): JSONObject? {
        val json = getAsString(key) ?: return null
        return try {
            JSONObject(json)
        } catch (e: Exception) {
            null
        }
    }

    // =======================================
    // ============ JSONArray 数据 读写 =============
    // =======================================

    /**
     * 保存 JSONArray数据 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的JSONArray数据
     */
    fun put(key: String, value: JSONArray) {
        put(key, value.toString())
    }

    /**
     * 保存 JSONArray数据 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的JSONArray数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: JSONArray, saveTime: Int) {
        put(key, value.toString(), saveTime)
    }

    /**
     * 读取JSONArray数据
     *
     * @return JSONArray数据
     */
    fun getAsJSONArray(key: String): JSONArray? {
        val json = getAsString(key)
        return try {
            JSONArray(json)
        } catch (e: Exception) {
            null
        }

    }

    // =======================================
    // ============== byte 数据 读写 =============
    // =======================================

    /**
     * 保存 byte数据 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的数据
     */
    fun put(key: String, value: ByteArray) {
        mCache?.put(key, value.size.toLong()) { file -> file.writeBytes(value) }
    }

    /**
     * 保存 byte数据 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: ByteArray, saveTime: Int) {
        if (saveTime == 0) {
            put(key, value)
            return
        }
        val header = Utils.createDateInfo(saveTime).toByteArray(Charsets.US_ASCII)
        mCache?.put(key, header.size.toLong() + value.size.toLong()) { file ->
            file.outputStream().use { output ->
                output.write(header)
                output.write(value)
            }
        }
    }

    /**
     * 获取 byte 数据
     *
     * @return byte 数据
     */
    fun getAsBinary(key: String): ByteArray? {
        val cache = mCache ?: return null
        return cache.read(key) { file ->
            try {
                val data = file.readBytes()
                val dateInfo = Utils.dateInfo(data)
                if (dateInfo != null && System.currentTimeMillis() >= dateInfo.deadline) {
                    cache.removeFile(file)
                    null
                } else {
                    if (dateInfo == null) data else data.copyOfRange(dateInfo.contentOffset, data.size)
                }
            } catch (e: Exception) {
                e.printOnDebug()
                null
            }
        }
    }

    /**
     * 保存 Serializable数据到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的value
     * @param saveTime 保存的时间，单位：秒
     */
    @JvmOverloads
    fun put(key: String, value: Serializable, saveTime: Int = -1) {
        try {
            val byteArrayOutputStream = ByteArrayOutputStream()
            ObjectOutputStream(byteArrayOutputStream).use { oos ->
                oos.writeObject(value)
                val data = byteArrayOutputStream.toByteArray()
                if (saveTime != -1) {
                    put(key, data, saveTime)
                } else {
                    put(key, data)
                }
            }
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }

    /**
     * 读取 Serializable数据
     *
     * @return Serializable 数据
     */
    fun getAsObject(key: String): Any? {
        val data = getAsBinary(key)
        if (data != null) {
            var bis: ByteArrayInputStream? = null
            var ois: ObjectInputStream? = null
            try {
                bis = ByteArrayInputStream(data)
                ois = ObjectInputStream(bis)
                return ois.readObject()
            } catch (e: Exception) {
                e.printOnDebug()
            } finally {
                try {
                    bis?.close()
                } catch (e: IOException) {
                    e.printOnDebug()
                }

                try {
                    ois?.close()
                } catch (e: IOException) {
                    e.printOnDebug()
                }

            }
        }
        return null

    }

    // =======================================
    // ============== bitmap 数据 读写 =============
    // =======================================

    /**
     * 保存 bitmap 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的bitmap数据
     */
    fun put(key: String, value: Bitmap) {
        put(key, Utils.bitmap2Bytes(value))
    }

    /**
     * 保存 bitmap 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的 bitmap 数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: Bitmap, saveTime: Int) {
        put(key, Utils.bitmap2Bytes(value), saveTime)
    }

    /**
     * 读取 bitmap 数据
     *
     * @return bitmap 数据
     */
    fun getAsBitmap(key: String): Bitmap? {
        return getAsBinary(key)?.let(Utils::bytes2Bitmap)
    }

    // =======================================
    // ============= drawable 数据 读写 =============
    // =======================================

    /**
     * 保存 drawable 到 缓存中
     *
     * @param key   保存的key
     * @param value 保存的drawable数据
     */
    fun put(key: String, value: Drawable) {
        put(key, Utils.drawable2Bitmap(value))
    }

    /**
     * 保存 drawable 到 缓存中
     *
     * @param key      保存的key
     * @param value    保存的 drawable 数据
     * @param saveTime 保存的时间，单位：秒
     */
    fun put(key: String, value: Drawable, saveTime: Int) {
        put(key, Utils.drawable2Bitmap(value), saveTime)
    }

    /**
     * 读取 Drawable 数据
     *
     * @return Drawable 数据
     */
    fun getAsDrawable(key: String): Drawable? {
        return getAsBinary(key)?.let(Utils::bytes2Bitmap)?.let(Utils::bitmap2Drawable)
    }

    /**
     * 获取缓存文件
     *
     * @return value 缓存的文件
     */
    fun file(key: String): File? {
        return mCache?.find(key)
    }

    /**
     * 移除某个key
     *
     * @return 是否移除成功
     */
    fun remove(key: String): Boolean {
        return mCache?.remove(key) == true
    }

    /**
     * 清除所有数据
     */
    fun clear() {
        mCache?.clear()
    }

    /**
     * @author 杨福海（michael） www.yangfuhai.com
     * @version 1.0
     * title 时间计算工具类
     */
    private object Utils {

        // 13 位时间戳、分隔符、最长 11 位有符号 Int 秒数及末尾空格。
        private const val MAX_DATE_INFO_LENGTH = 26

        class DateInfo(val deadline: Long, val contentOffset: Int)

        fun dateInfo(text: String): DateInfo? = parseDateInfo(text.length) { text[it].code }

        fun dateInfo(data: ByteArray): DateInfo? = parseDateInfo(data.size) { data[it].toInt() }

        /** 无效前缀视为普通内容；解析开销不随缓存内容长度增长。 */
        private inline fun parseDateInfo(size: Int, charAt: (Int) -> Int): DateInfo? {
            if (size < 16 || charAt(13) != '-'.code) return null
            var savedAt = 0L
            for (i in 0 until 13) {
                val digit = charAt(i) - '0'.code
                if (digit !in 0..9) return null
                savedAt = savedAt * 10L + digit
            }

            var index = 14
            val negative = charAt(index) == '-'.code
            if (negative) index++
            val firstDigit = index
            var seconds = 0L
            val end = minOf(size, MAX_DATE_INFO_LENGTH)
            while (index < end) {
                val char = charAt(index)
                if (char == ' '.code) {
                    if (index == firstDigit) return null
                    val signedSeconds = if (negative) -seconds else seconds
                    if (signedSeconds !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) return null
                    return DateInfo(savedAt + signedSeconds * 1_000L, index + 1)
                }
                val digit = char - '0'.code
                if (digit !in 0..9) return null
                seconds = seconds * 10L + digit
                if (seconds > Int.MAX_VALUE.toLong() + 1L) return null
                index++
            }
            return null
        }

        fun createDateInfo(second: Int): String {
            val currentTime = System.currentTimeMillis().toString().padStart(13, '0')
            return "$currentTime-$second "
        }

        /*
         * Bitmap → byte[]
         */
        fun bitmap2Bytes(bm: Bitmap): ByteArray {
            val byteArrayOutputStream = ByteArrayOutputStream()
            bm.compress(Bitmap.CompressFormat.PNG, 100, byteArrayOutputStream)
            return byteArrayOutputStream.toByteArray()
        }

        /*
         * byte[] → Bitmap
         */
        fun bytes2Bitmap(b: ByteArray): Bitmap? {
            return if (b.isEmpty()) {
                null
            } else BitmapFactory.decodeByteArray(b, 0, b.size)
        }

        /*
         * Drawable → Bitmap
         */
        fun drawable2Bitmap(drawable: Drawable): Bitmap {
            // 取 drawable 的长宽
            val w = drawable.intrinsicWidth
            val h = drawable.intrinsicHeight
            // 取 drawable 的颜色格式
            @Suppress("DEPRECATION")
            val config = if (drawable.opacity != PixelFormat.OPAQUE)
                Bitmap.Config.ARGB_8888
            else
                Bitmap.Config.RGB_565
            // 建立对应 bitmap
            val bitmap = Bitmap.createBitmap(w, h, config)
            // 建立对应 bitmap 的画布
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, w, h)
            // 把 drawable 内容画到画布中
            drawable.draw(canvas)
            return bitmap
        }

        /*
         * Bitmap → Drawable
         */
        fun bitmap2Drawable(bm: Bitmap?): Drawable? {
            return if (bm == null) {
                null
            } else BitmapDrawable(appCtx.resources, bm)
        }
    }

    private class CacheEntry(var size: Long, var lastModified: Long)

    /**
     * Keeps the on-disk cache accounting and the file operations under one lock.
     *
     * The old implementation scanned asynchronously and accounted for a file only after
     * writing it. A concurrent overwrite or a missing eviction candidate could therefore
     * make the counters diverge from disk (and an oversized file could spin forever).
     */
    open inner class ACacheManager(
        private val cacheDir: File,
        private val sizeLimit: Long,
        private val countLimit: Int
    ) {
        private val lock = Any()
        private val entries = LinkedHashMap<File, CacheEntry>(16, 0.75f, true)
        private var cacheSize = 0L
        private val initializationComplete = CountDownLatch(1)

        init {
            val initializationThread = Thread({
                try {
                    synchronized(lock) {
                        scanLocked()
                    }
                } catch (e: Exception) {
                    e.printOnDebug()
                } finally {
                    initializationComplete.countDown()
                }
            }, "ACache-initial-scan")
            try {
                initializationThread.start()
            } catch (e: Exception) {
                e.printOnDebug()
                try {
                    synchronized(lock) {
                        scanLocked()
                    }
                } catch (scanError: Exception) {
                    scanError.printOnDebug()
                } finally {
                    initializationComplete.countDown()
                }
            }
        }

        private fun awaitInitialization() {
            var interrupted = false
            while (true) {
                try {
                    initializationComplete.await()
                    break
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }

        fun newFile(key: String): File {
            return File(cacheDir, key.hashCode().toString())
        }

        /** Writes and accounts for one key atomically with other operations. */
        fun put(key: String, valueSize: Long, write: (File) -> Unit) {
            awaitInitialization()
            synchronized(lock) {
                val file = newFile(key).absoluteFile
                // 非普通文件目标无法写入，必须在淘汰其他正常缓存之前拒绝。
                if (!refreshFileLocked(file) && file.exists()) return
                var previousSize = entries[file]?.size ?: 0L
                if (countLimit <= 0 || sizeLimit < 0L || valueSize > sizeLimit) {
                    removeFileLocked(file)
                    return
                }

                fun hasCapacity(): Boolean {
                    val oldEntryCount = if (entries.containsKey(file)) 1 else 0
                    return entries.size - oldEntryCount < countLimit &&
                        valueSize <= sizeLimit - (cacheSize - previousSize)
                }

                if (!hasCapacity()) {
                    reconcileLocked()
                    previousSize = entries[file]?.size ?: 0L
                    val candidates = entries.keys.filter { it != file }
                    for (candidate in candidates) {
                        if (hasCapacity()) break
                        removeFileLocked(candidate)
                    }
                }
                if (!hasCapacity()) return

                try {
                    write(file)
                    val actualSize = file.length()
                    val entry = entries[file]
                    cacheSize += actualSize - (entry?.size ?: 0L)
                    val now = System.currentTimeMillis()
                    if (entry == null) {
                        entries[file] = CacheEntry(actualSize, now)
                    } else {
                        entry.size = actualSize
                        entry.lastModified = now
                    }
                    file.setLastModified(now)
                } catch (e: Exception) {
                    // 已截断的目标可能只含半截数据，不能继续作为有效缓存命中。
                    removeFileLocked(file)
                    e.printOnDebug()
                }
            }
        }

        /** Registers a file that was written by a caller outside this manager. */
        fun put(file: File) {
            awaitInitialization()
            synchronized(lock) {
                registerLocked(file)
            }
        }

        /** Reads and updates LRU state atomically with deletion/overwrite. */
        fun <T> read(key: String, read: (File) -> T?): T? {
            awaitInitialization()
            synchronized(lock) {
                val file = newFile(key)
                if (!refreshFileLocked(file, touch = true)) return null
                return read(file)
            }
        }

        /** Returns an existing regular cache file without registering a miss. */
        fun find(key: String): File? {
            awaitInitialization()
            synchronized(lock) {
                val file = newFile(key)
                return if (refreshFileLocked(file)) file else null
            }
        }

        /** Retains the historical manager accessor without tracking missing paths. */
        operator fun get(key: String): File {
            awaitInitialization()
            val file = newFile(key)
            synchronized(lock) { refreshFileLocked(file, touch = true) }
            return file
        }

        fun remove(key: String): Boolean {
            awaitInitialization()
            synchronized(lock) {
                return removeFileLocked(newFile(key))
            }
        }

        /** Removes files and retains accounting for files that could not be deleted. */
        fun clear() {
            awaitInitialization()
            synchronized(lock) {
                try {
                    cacheDir.listFiles()?.forEach { if (it.isFile) it.delete() }
                } catch (e: Exception) {
                    e.printOnDebug()
                }
                entries.clear()
                cacheSize = 0L
                scanLocked()
            }
        }

        /** Keeps expiration deletion inside the same transaction as its read. */
        fun removeFile(file: File): Boolean {
            awaitInitialization()
            synchronized(lock) {
                return removeFileLocked(file)
            }
        }

        private fun scanLocked() {
            entries.clear()
            cacheSize = 0L
            val files = try {
                cacheDir.listFiles()?.filter { it.isFile }
                    ?.map { file ->
                        Triple(file.absoluteFile, file.lastModified(), file.length())
                    }
                    ?.sortedWith(
                        compareBy<Triple<File, Long, Long>> { it.second }
                            .thenBy { it.first.name }
                    )
            } catch (e: Exception) {
                e.printOnDebug()
                null
            } ?: return
            files.forEach { (file, lastModified, size) ->
                entries[file] = CacheEntry(size, lastModified)
                cacheSize += size
            }
        }

        /** Removes externally deleted files and refreshes sizes for external replacements. */
        private fun reconcileLocked() {
            val iterator = entries.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val file = entry.key
                if (!file.isFile) {
                    cacheSize -= entry.value.size
                    iterator.remove()
                } else {
                    val actualSize = file.length()
                    if (actualSize != entry.value.size) {
                        cacheSize += actualSize - entry.value.size
                        entry.value.size = actualSize
                    }
                }
            }
            if (cacheSize < 0L) cacheSize = 0L
        }

        private fun refreshFileLocked(file: File, touch: Boolean = false): Boolean {
            val absolute = file.absoluteFile
            if (!absolute.isFile) {
                removeEntryLocked(absolute)
                return false
            }

            val size = absolute.length()
            var entry = entries[absolute]
            cacheSize += size - (entry?.size ?: 0L)
            if (entry == null) {
                entry = CacheEntry(size, absolute.lastModified())
                entries[absolute] = entry
            } else {
                entry.size = size
            }
            if (touch) {
                val now = System.currentTimeMillis()
                if (now < entry.lastModified ||
                    now - entry.lastModified >= ACCESS_TIME_WRITE_INTERVAL_MILLIS
                ) {
                    absolute.setLastModified(now)
                    // 更新尝试时间，避免文件系统拒绝修改时间时每次命中仍重试。
                    entry.lastModified = now
                }
            }
            return true
        }

        private fun registerLocked(file: File) {
            val absolute = file.absoluteFile
            if (!absolute.isFile) {
                removeEntryLocked(absolute)
                return
            }
            refreshFileLocked(absolute)
            val valueSize = absolute.length()
            if (countLimit <= 0 || sizeLimit < 0L || valueSize > sizeLimit) {
                removeFileLocked(absolute)
                return
            }

            removeEntryLocked(absolute)
            fun hasCapacity(): Boolean =
                entries.size < countLimit && valueSize <= sizeLimit - cacheSize

            if (!hasCapacity()) {
                reconcileLocked()
                val candidates = entries.keys.toList()
                for (candidate in candidates) {
                    if (hasCapacity()) break
                    removeFileLocked(candidate)
                }
            }
            if (hasCapacity()) {
                val now = System.currentTimeMillis()
                absolute.setLastModified(now)
                entries[absolute] = CacheEntry(valueSize, now)
                cacheSize += valueSize
            } else {
                removeFileLocked(absolute)
            }
        }

        private fun removeEntryLocked(file: File) {
            val removed = entries.remove(file.absoluteFile)
            if (removed != null) cacheSize -= removed.size
        }

        private fun removeFileLocked(file: File): Boolean {
            val absolute = file.absoluteFile
            if (!absolute.isFile) {
                removeEntryLocked(absolute)
                return false
            }
            val deleted = absolute.delete()
            if (deleted) removeEntryLocked(absolute) else refreshFileLocked(absolute)
            return deleted
        }
    }

}