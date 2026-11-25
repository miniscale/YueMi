package io.legado.app.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.Serializable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ACacheTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test(timeout = 5_000)
    fun `byte limit eviction uses the exact stored byte size`() {
        val cache = newCache(folder.newFolder(), maxSize = 6)
        val bytes = byteArrayOf(1, 2, 3)
        cache.put("text", "中")
        cache.put("binary", bytes)
        assertArrayEquals(bytes, cache.getAsBinary("binary"))
        assertEquals("中", cache.getAsString("text"))

        cache.put("third", "!")
        assertNull(cache.file("binary"))
        cache.put("text", "aa")
        cache.put("exact", "abc")
        assertEquals("!", cache.getAsString("third"))
        assertEquals("aa", cache.getAsString("text"))
        assertEquals("abc", cache.getAsString("exact"))

        assertTrue(cache.remove("text"))
        cache.put("reuse", "ab")
        assertEquals("!", cache.getAsString("third"))
        assertEquals("abc", cache.getAsString("exact"))
        assertEquals("ab", cache.getAsString("reuse"))
        cache.clear()
        cache.put("full", "123456")
        assertEquals("123456", cache.getAsString("full"))
    }

    @Test(timeout = 5_000)
    fun `oversized first entry is skipped and the cache remains usable`() {
        val cache = newCache(folder.newFolder(), maxSize = 4)

        cache.put("oversized", ByteArray(5))
        assertNull(cache.file("oversized"))
        assertNull(cache.getAsBinary("oversized"))
        cache.put("valid", "safe")
        assertEquals("safe", cache.getAsString("valid"))
    }

    @Test(timeout = 5_000)
    fun `oversized overwrite invalidates only its own old value`() {
        val dir = folder.newFolder()
        val cache = newCache(dir, maxSize = 10)
        cache.put("a", "old")
        cache.put("b", "safe")

        cache.put("a", ByteArray(11) { 1 })

        assertNull(cache.getAsString("a"))
        assertNull(cache.file("a"))
        assertFalse(cacheFile(dir, "a").exists())
        assertEquals("safe", cache.getAsString("b"))
    }

    @Test(timeout = 5_000)
    fun `non-file write targets do not evict valid entries`() {
        val dir = folder.newFolder()
        val blockedTarget = cacheFile(dir, "directory")
        assertTrue(blockedTarget.mkdir())
        val cache = newCache(dir, maxCount = 1)
        cache.put("keeper", "safe")

        cache.put("directory", "x")

        assertEquals("safe", cache.getAsString("keeper"))
        assertNull(cache.file("directory"))
        assertTrue(blockedTarget.isDirectory)
    }

    @Test(timeout = 5_000)
    fun `failed eviction and clear preserve accounting without retrying forever`() {
        val dir = folder.newFolder()
        cacheFile(dir, "keeper").writeText("safe")
        val cache = newCache(UndeletableDirectoryFile(dir.absolutePath), maxSize = 4, maxCount = 2)

        cache.put("incoming", "x")
        assertNull(cache.file("incoming"))
        assertEquals("safe", cache.getAsString("keeper"))

        cache.clear()
        cache.put("incoming", "x")
        assertNull(cache.file("incoming"))
        assertEquals("safe", cache.getAsString("keeper"))
        assertEquals(setOf(cacheFile(dir, "keeper")), cacheEntries(cache).keys)
    }

    @Test(timeout = 5_000)
    fun `expired entries release size and count slots`() {
        val cache = newCache(folder.newFolder(), maxCount = 2, maxSize = 20)
        cache.put("keeper", "ok")
        cache.put("expired", "x", -1)

        assertNull(cache.getAsString("expired"))
        cache.put("reused", "123456789012345678")

        assertEquals("ok", cache.getAsString("keeper"))
        assertEquals("123456789012345678", cache.getAsString("reused"))
    }

    @Test
    fun `misses and non-files leave no eviction metadata`() {
        val dir = folder.newFolder()
        assertTrue(cacheFile(dir, "directory").mkdir())
        val cache = newCache(dir)
        repeat(20) { i ->
            assertNull(cache.getAsString("text-$i"))
            assertNull(cache.getAsBinary("bytes-$i"))
            assertFalse(cache.remove("remove-$i"))
        }
        assertNull(cache.file("directory"))
        cache.put("actual", "value")

        // Disk observations alone cannot detect a silently growing in-memory index.
        assertEquals(setOf(cacheFile(dir, "actual")), cacheEntries(cache).keys)
    }

    @Test(timeout = 5_000)
    fun `roomy writes skip reconciling unrelated files until capacity is tight`() {
        val dir = folder.newFolder()
        cacheFile(dir, "lost").writeText("x")
        cacheFile(dir, "keeper").writeText("k")
        val cache = newCache(dir, maxSize = 10)
        assertEquals("k", cache.getAsString("keeper"))
        assertTrue(cacheFile(dir, "lost").delete())

        cache.put("small", "x")
        assertTrue(cacheEntries(cache).containsKey(cacheFile(dir, "lost")))

        cache.put("fills", ByteArray(8) { 1 })

        assertFalse(cacheEntries(cache).containsKey(cacheFile(dir, "lost")))
        assertEquals("k", cache.getAsString("keeper"))
        assertEquals("x", cache.getAsString("small"))
        assertEquals(8, cache.getAsBinary("fills")!!.size)
    }

    @Test(timeout = 5_000)
    fun `first operation waits for the asynchronous initial scan`() {
        val dir = folder.newFolder()
        cacheFile(dir, "existing").writeText("old")
        val scanStarted = CountDownLatch(1)
        val releaseScan = CountDownLatch(1)
        val blockingDir = BlockingDirectoryFile(dir.absolutePath, scanStarted, releaseScan)
        val cache = newCache(blockingDir, maxCount = 1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            assertTrue(scanStarted.await(2, TimeUnit.SECONDS))
            val write = executor.submit { cache.put("new", "new") }
            assertFalse(write.isDone)
            releaseScan.countDown()
            write.get(2, TimeUnit.SECONDS)
            assertNull(cache.file("existing"))
            assertEquals("new", cache.getAsString("new"))
        } finally {
            releaseScan.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `count limit applies to files and hits determine eviction order`() {
        val cache = newCache(folder.newFolder(), maxCount = 2)
        cache.put("first", "old")
        cache.put("second", "second")
        assertEquals("old", cache.getAsString("first"))
        cache.put("third", "third")

        assertEquals("old", cache.getAsString("first"))
        assertNull(cache.file("second"))
        assertEquals("third", cache.getAsString("third"))
        cache.put("first", "new")
        assertEquals("new", cache.getAsString("first"))
        assertEquals("third", cache.getAsString("third"))
        val disabled = newCache(folder.newFolder(), maxCount = 0)
        disabled.put("item", "value")
        assertNull(disabled.file("item"))
    }

    @Test
    fun `expiration remove and clear release cache slots`() {
        val cache = newCache(folder.newFolder(), maxCount = 2)
        cache.put("expired-text", "expired", -1)
        cache.put("expired-bytes", byteArrayOf(1), -1)
        assertNull(cache.getAsString("expired-text"))
        assertNull(cache.getAsBinary("expired-bytes"))
        assertNull(cache.file("expired-text"))
        assertNull(cache.file("expired-bytes"))

        cache.put("keeper", "keep")
        cache.put("removed", "remove")
        assertTrue(cache.remove("removed"))
        assertFalse(cache.remove("removed"))
        cache.put("replacement", "new")
        assertEquals("keep", cache.getAsString("keeper"))
        assertEquals("new", cache.getAsString("replacement"))

        cache.clear()
        assertNull(cache.file("keeper"))
        assertNull(cache.file("replacement"))
        cache.put("one", "one")
        cache.put("two", "two")
        assertEquals("one", cache.getAsString("one"))
        assertEquals("two", cache.getAsString("two"))
    }

    @Test
    fun `a lost newer file frees space before eviction of an older file`() {
        val dir = folder.newFolder()
        val cache = newCache(dir, maxCount = 2)
        cache.put("keeper", "keep")
        cache.put("lost", "lost")
        assertTrue(cacheFile(dir, "lost").delete())

        cache.put("incoming", "new")

        assertEquals("keep", cache.getAsString("keeper"))
        assertEquals("new", cache.getAsString("incoming"))
        assertNull(cache.getAsString("lost"))
    }

    @Test
    fun `initial scan counts existing files and restores disk recency`() {
        val dir = folder.newFolder()
        cacheFile(dir, "old").run {
            writeText("old")
            assertTrue(setLastModified(1_600_000_000_000L))
        }
        cacheFile(dir, "recent").run {
            writeText("recent")
            assertTrue(setLastModified(1_600_000_120_000L))
        }
        val cache = newCache(dir, maxCount = 2)
        cache.put("incoming", "new")

        assertNull(cache.file("old"))
        assertEquals("recent", cache.getAsString("recent"))
        assertEquals("new", cache.getAsString("incoming"))
    }

    @Test
    fun `concurrent same-key writes after opening keep one complete value and one slot`() {
        val dir = folder.newFolder()
        cacheFile(dir, "keeper").writeText("keep")
        val cache = newCache(dir, maxCount = 2)
        val data = listOf(ByteArray(4096) { 1 }, ByteArray(4096) { 2 })
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val writes = data.map { value ->
                executor.submit {
                    assertTrue(start.await(10, TimeUnit.SECONDS))
                    repeat(20) {
                        cache.put("shared", value)
                        val result = cache.getAsBinary("shared")
                        assertTrue(result != null && data.any { it.contentEquals(result) })
                    }
                }
            }
            start.countDown()
            writes.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            executor.shutdownNow()
        }
        assertEquals("keep", cache.getAsString("keeper"))
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test
    fun `malformed expiration prefixes preserve the complete value`() {
        val cache = newCache(folder.newFolder())
        val values = listOf(
            "abcdefghijklm-x payload",
            "1234567890123-nope payload",
            "1234567890123-2147483648 payload",
            "1234567890123--2147483649 payload",
            "1234567890123-9999999999999999999999999 payload",
            "1234567890123- payload",
            "1234567890123-1x payload",
            "1234567890123-1无空格",
        )
        values.forEachIndexed { i, value ->
            cache.put("text-$i", value)
            cache.put("bytes-$i", value.toByteArray(Charsets.UTF_8))
            assertEquals(value, cache.getAsString("text-$i"))
            assertArrayEquals(value.toByteArray(Charsets.UTF_8), cache.getAsBinary("bytes-$i"))
        }
    }

    @Test
    fun `legacy headers with zero padded timestamps expire correctly`() {
        val dir = folder.newFolder()
        cacheFile(dir, "text").writeText("0000000000000-1 expired")
        cacheFile(dir, "bytes").writeText("0000000000001-1 expired")
        val cache = newCache(dir)

        assertNull(cache.getAsString("text"))
        assertNull(cache.getAsBinary("bytes"))
        assertNull(cache.file("text"))
        assertNull(cache.file("bytes"))
    }

    @Test
    fun `expiration keeps unicode empty values and signed Int durations compatible`() {
        val cache = newCache(folder.newFolder())
        val text = "中文🙂\n第二行"
        cache.put("text", text, Int.MAX_VALUE)
        cache.put("bytes", byteArrayOf(0, -1, 32), Int.MAX_VALUE)
        cache.put("empty-text", "", Int.MAX_VALUE)
        cache.put("empty-bytes", byteArrayOf(), Int.MAX_VALUE)
        assertEquals(text, cache.getAsString("text"))
        assertArrayEquals(byteArrayOf(0, -1, 32), cache.getAsBinary("bytes"))
        assertEquals("", cache.getAsString("empty-text"))
        assertArrayEquals(byteArrayOf(), cache.getAsBinary("empty-bytes"))

        cache.put("text", text, Int.MIN_VALUE)
        cache.put("bytes", byteArrayOf(1), Int.MIN_VALUE)
        assertNull(cache.getAsString("text"))
        assertNull(cache.getAsBinary("bytes"))
        cache.put("text", text, 0)
        cache.put("bytes", byteArrayOf(2), 0)
        assertEquals(text, cache.file("text")!!.readText())
        assertArrayEquals(byteArrayOf(2), cache.file("bytes")!!.readBytes())

        val objectValue: Serializable = arrayListOf("saved", "without expiration")
        cache.put("object", objectValue)
        assertEquals(objectValue, cache.getAsObject("object"))
    }

    @Test
    fun `frequent hits keep memory recency without rewriting recent disk timestamps`() {
        val dir = folder.newFolder()
        val first = cacheFile(dir, "first")
        val recentTime = System.currentTimeMillis() - 2_000L
        first.writeText("first")
        assertTrue(first.setLastModified(recentTime))
        cacheFile(dir, "second").run {
            writeText("second")
            assertTrue(setLastModified(recentTime + 1_000L))
        }
        val cache = newCache(dir, maxCount = 2)

        repeat(20) { assertEquals("first", cache.getAsString("first")) }

        assertEquals(recentTime, first.lastModified())
        cache.put("incoming", "new")
        assertEquals("first", cache.getAsString("first"))
        assertNull(cache.file("second"))
    }

    @Test
    fun `old disk timestamps are refreshed for LRU recovery on reopen`() {
        val dir = folder.newFolder()
        val oldTime = System.currentTimeMillis() - 120_000L
        val first = cacheFile(dir, "first")
        first.writeText("first")
        assertTrue(first.setLastModified(oldTime))
        cacheFile(dir, "second").run {
            writeText("second")
            assertTrue(setLastModified(oldTime + 1_000L))
        }
        val cache = newCache(dir, maxCount = 2)
        val beforeRead = System.currentTimeMillis()

        assertEquals("first", cache.getAsString("first"))
        assertTrue(first.lastModified() >= beforeRead)
        val reopened = newCache(dir, maxCount = 2)
        reopened.put("incoming", "new")
        assertEquals("first", reopened.getAsString("first"))
        assertNull(reopened.file("second"))
    }

    @Test
    fun `expiration headers count toward the exact byte limit`() {
        val dir = folder.newFolder()
        val payload = byteArrayOf(0, -1, 32)
        // 13 timestamp bytes, '-', ten duration digits and a space precede the payload.
        val cache = newCache(dir, maxSize = 28)
        cache.put("exact", payload, Int.MAX_VALUE)
        assertEquals(28L, cacheFile(dir, "exact").length())
        assertArrayEquals(payload, cache.getAsBinary("exact"))

        cache.put("oversized", payload + 1.toByte(), Int.MAX_VALUE)
        assertNull(cache.file("oversized"))
        assertArrayEquals(payload, cache.getAsBinary("exact"))
    }

    @Test
    fun `clock rollback does not suppress disk recency updates indefinitely`() {
        val dir = folder.newFolder()
        val file = cacheFile(dir, "future")
        file.writeText("value")
        assertTrue(file.setLastModified(System.currentTimeMillis() + 120_000L))
        val cache = newCache(dir)
        val beforeRead = System.currentTimeMillis()

        assertEquals("value", cache.getAsString("future"))
        assertTrue(file.lastModified() >= beforeRead)
        assertTrue(file.lastModified() <= System.currentTimeMillis())
    }

    @Test
    fun `failed writes discard partial content and release its slot`() {
        val cache = newCache(folder.newFolder(), maxSize = 7, maxCount = 2)
        cache.put("keeper", "safe")
        cache.put("target", "old")

        cacheManager(cache).put("target", 3L) { file ->
            file.writeText("pa")
            throw IOException("Simulated interrupted cache write")
        }

        assertNull(cache.getAsString("target"))
        assertNull(cache.file("target"))
        cache.put("replacement", "new")
        assertEquals("safe", cache.getAsString("keeper"))
        assertEquals("new", cache.getAsString("replacement"))
    }

    private class UndeletableDirectoryFile(path: String) : File(path) {
        override fun listFiles(): Array<File>? = super.listFiles()
            ?.map { UndeletableFile(it.absolutePath) }
            ?.toTypedArray()
    }

    private class UndeletableFile(path: String) : File(path) {
        override fun getAbsoluteFile(): File = this
        override fun delete(): Boolean = false
    }

    private class BlockingDirectoryFile(
        path: String,
        private val scanStarted: CountDownLatch,
        private val releaseScan: CountDownLatch,
    ) : File(path) {
        override fun listFiles(): Array<File>? {
            scanStarted.countDown()
            check(releaseScan.await(2, TimeUnit.SECONDS)) { "Initial scan was not released" }
            return super.listFiles()
        }
    }

    private fun cacheManager(cache: ACache): ACache.ACacheManager =
        ACache::class.java.getDeclaredField("mCache")
            .apply { isAccessible = true }.get(cache) as ACache.ACacheManager

    private fun cacheEntries(cache: ACache): Map<*, *> {
        val manager = cacheManager(cache)
        return manager.javaClass.getDeclaredField("entries")
            .apply { isAccessible = true }.get(manager) as Map<*, *>
    }

    // Exercise the real disk paths without calling Android's Process.myPid in the factory.
    private fun newCache(
        dir: File,
        maxSize: Long = Long.MAX_VALUE,
        maxCount: Int = Int.MAX_VALUE,
    ): ACache {
        val constructor = ACache::class.java.getDeclaredConstructor(
            File::class.java, Long::class.java, Int::class.java,
        )
        constructor.isAccessible = true
        return constructor.newInstance(dir, maxSize, maxCount)
    }

    private fun cacheFile(dir: File, key: String): File = File(dir, key.hashCode().toString())
}
