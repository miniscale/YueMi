package io.legado.app.help.book

import com.google.gson.Gson
import org.junit.After
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 使用真实清单文件验证全局持有上限与删除失效，不依赖 GC 时序。 */
class CacheManifestMemoryTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @After
    fun tearDown() {
        CacheManifestHelper.clearMemoryCache()
    }

    @Test
    fun `recently used manifests survive while old manifests are evicted`() {
        CacheManifestHelper.clearMemoryCache()
        val payload = "x".repeat(600_000)
        val first = manifestFile("first", payload)
        val recent = manifestFile("recent", payload)
        val oldValue = CacheManifestHelper.read(first)
        val recentValue = CacheManifestHelper.read(recent)
        repeat(4) { CacheManifestHelper.read(manifestFile("book-$it", payload)) }
        // 保持第二项为近期访问项；下一个大小相近的文件应淘汰第一项。
        assertSame(recentValue, CacheManifestHelper.read(recent))
        CacheManifestHelper.read(manifestFile("overflow", payload))
        assertNotSame(oldValue, CacheManifestHelper.read(first))
        assertSame(recentValue, CacheManifestHelper.read(recent))
    }

    @Test
    fun `small manifests retain at most thirty two snapshots`() {
        CacheManifestHelper.clearMemoryCache()
        val files = (0 until 32).map { manifestFile("small-$it") }
        val snapshots = files.map { checkNotNull(CacheManifestHelper.read(it)) }
        files.forEachIndexed { index, file ->
            assertSame(snapshots[index], CacheManifestHelper.read(file))
        }
        // 即使很小的文件也计入最小权重，以限制其对象图的累积。
        CacheManifestHelper.read(manifestFile("small-overflow"))
        assertSame(snapshots.last(), CacheManifestHelper.read(files.last()))
        assertNotSame(snapshots.first(), CacheManifestHelper.read(files.first()))
    }

    @Test
    fun `oversized manifest is returned without evicting the working set`() {
        CacheManifestHelper.clearMemoryCache()
        val small = manifestFile("small")
        val smallValue = CacheManifestHelper.read(small)
        val huge = manifestFile("huge", "x".repeat(4 * 1024 * 1024))
        val first = CacheManifestHelper.read(huge)
        assertNotSame(first, CacheManifestHelper.read(huge))
        assertSame(smallValue, CacheManifestHelper.read(small))
    }

    @Test
    fun `missing file drops memo even when it is recreated with the same timestamp`() {
        val file = manifestFile("deleted")
        val modified = file.lastModified()
        val original = file.readText()
        val oldValue = CacheManifestHelper.read(file)
        check(file.delete())
        assertNull(CacheManifestHelper.read(file))
        // 两个元数据字段都与旧文件相同；此时需要依靠文件缺失时的失效处理。
        file.writeText(original.replace("deleted", "changed"))
        check(file.setLastModified(modified))
        val replacement = CacheManifestHelper.read(file)
        assertNotSame(oldValue, replacement)
        org.junit.Assert.assertEquals("changed", replacement?.name)
    }

    @Test
    fun `directory and global invalidation release cached snapshots`() {
        val first = manifestFile("one")
        val second = manifestFile("two")
        val one = CacheManifestHelper.read(first)
        val two = CacheManifestHelper.read(second)
        CacheManifestHelper.invalidateCacheDir(first.parentFile!!)
        assertNotSame(one, CacheManifestHelper.read(first))
        assertSame(two, CacheManifestHelper.read(second))
        CacheManifestHelper.clearMemoryCache()
        assertNotSame(two, CacheManifestHelper.read(second))
    }

    private fun manifestFile(name: String, variable: String = ""): File {
        val dir = temporaryFolder.newFolder(name)
        return File(dir, CacheManifestHelper.MANIFEST_FILE_NAME).apply {
            writeText(Gson().toJson(CacheBookManifest(
                name = name,
                chapters = listOf(CacheChapterManifest(index = 1, variable = variable)),
            )))
        }
    }
}
