package io.legado.app.help.book

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.entities.BookChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** 只在全新隔离目录验证 Android 默认发布器；不读写书架、数据库或偏好。 */
@RunWith(AndroidJUnit4::class)
class SourceChangeCacheMigratorAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun internalStoragePublishesBodyMarkerAndImagesWithoutLosingSource() =
        withFreshRoot(context.cacheDir, "internal-success") { root ->
            val fixture = Fixture(root, withMarker = true, withImage = true)

            assertEquals(1, fixture.migrate())
            fixture.assertPublished()
            fixture.assertSourceIntact()
            assertNoTemps(root)
            assertEquals(0, fixture.migrate())
            fixture.assertPublished()
            fixture.assertSourceIntact()
            evidence("internal-success PUBLISHED_AND_IDEMPOTENT")
        }

    @Test
    fun externalStorageBodyMustPublishWithoutLosingSource() =
        withExternalCache("external-body") { root ->
            verifyPublishOutcome(root, "external-body", withMarker = false)
        }

    @Test
    fun externalStorageMarkerMustPublishBeforeBody() =
        withExternalCache("external-marker") { root ->
            verifyPublishOutcome(root, "external-marker", withMarker = true)
        }

    @Test
    fun actualBookCacheMustPublishWithoutLosingSource() {
        // 只读实际根路径；父目录不存在时显式跳过，不能为了测试创建或删除用户缓存根。
        val base = File(BookHelp.cachePath)
        if (!base.isDirectory) evidence("actual-book-cache UNAVAILABLE parent=$base")
        assumeTrue(base.isDirectory)
        withFreshRoot(base, "actual-book-cache") { root ->
            verifyPublishOutcome(root, "actual-book-cache", withMarker = true, withImage = true)
        }
    }

    @Test
    fun internalStorageKeepsExistingBodyMarkerAndImage() =
        withFreshRoot(context.cacheDir, "internal-existing") { root ->
            verifyExistingTargets(root, "internal-existing")
        }

    @Test
    fun externalStorageKeepsExistingBodyMarkerAndImage() =
        withExternalCache("external-existing") { root ->
            verifyExistingTargets(root, "external-existing")
        }

    @Test
    fun blockedMarkerReportsFailureBeforeBodyAndCanRetry() =
        withFreshRoot(context.cacheDir, "blocked-marker") { root ->
            val fixture = Fixture(root, withMarker = true)
            assertTrue(fixture.newDir.mkdir())
            assertTrue(fixture.targetMarker.mkdir())

            try {
                fixture.migrate()
                throw AssertionError("标记为目录时必须报告失败")
            } catch (_: IOException) {
                assertTrue(fixture.targetMarker.isDirectory)
                assertFalse(fixture.targetBody.exists())
                fixture.assertSourceIntact()
                assertNoTemps(root)
            }

            assertTrue(fixture.targetMarker.delete())
            assertEquals(1, fixture.migrate())
            fixture.assertPublished()
            fixture.assertSourceIntact()
            evidence("blocked-marker MARKER_BLOCKED_RETRY_PUBLISHED")
        }

    private fun verifyPublishOutcome(
        root: File,
        label: String,
        withMarker: Boolean,
        withImage: Boolean = false,
    ) {
        val fixture = Fixture(root, withMarker, withImage)
        val count = fixture.migrate()
        assertEquals(1, count)
        fixture.assertPublished()
        fixture.assertSourceIntact()
        assertNoTemps(root)
        evidence("$label PUBLISHED")
    }

    private fun verifyExistingTargets(root: File, label: String) {
        val fixture = Fixture(root, withMarker = true, withImage = true)
        assertTrue(fixture.newDir.mkdir())
        fixture.targetBody.writeText("new-body")
        fixture.targetMarker.writeText("new-marker")
        assertTrue(fixture.targetImage.parentFile!!.mkdir())
        fixture.targetImage.writeText("new-image")

        assertEquals(0, fixture.migrate())
        assertEquals("new-body", fixture.targetBody.readText())
        assertEquals("new-marker", fixture.targetMarker.readText())
        assertEquals("new-image", fixture.targetImage.readText())
        fixture.assertSourceIntact()
        assertNoTemps(root)
        evidence("$label EXISTING_PRESERVED")
    }

    private fun withExternalCache(label: String, block: (File) -> Unit) {
        val base = context.externalCacheDir
        if (base == null) evidence("$label UNAVAILABLE externalCacheDir=null")
        assumeTrue(base != null)
        withFreshRoot(requireNotNull(base), label, block)
    }

    private fun withFreshRoot(base: File, label: String, block: (File) -> Unit) {
        val root = File(base, "source-change-cache-probe-${System.nanoTime()}")
        // mkdir 失败时绝不接管已有目录，更不能在 finally 删除它。
        assertTrue("无法创建专属测试目录: $root", root.mkdir())
        try {
            evidence("$label ROOT=${root.absolutePath}")
            block(root)
            assertNoTemps(root)
        } finally {
            assertTrue("专属测试目录清理失败: $root", root.deleteRecursively())
            evidence("$label CLEANED")
        }
    }

    private fun assertNoTemps(root: File) {
        val leftovers = root.walkTopDown().filter {
            it.name.startsWith(".cache-migrate-") && it.name.endsWith(".tmp")
        }.toList()
        assertTrue("临时文件残留: $leftovers", leftovers.isEmpty())
    }

    private fun evidence(message: String) {
        instrumentation.sendStatus(0, Bundle().apply { putString("cacheProbeEvidence", message) })
    }

    private class Fixture(
        root: File,
        private val withMarker: Boolean = false,
        private val withImage: Boolean = false,
    ) {
        private val oldChapter = BookChapter(
            url = "probe:old-chapter", title = "第1章 风起", index = 0, bookUrl = "probe:old",
        )
        private val newChapter = BookChapter(
            url = "probe:new-chapter", title = "第一章 风起", index = 1, bookUrl = "probe:new",
        )
        private val oldDir = File(root, "old").apply { check(mkdir()) }
        val newDir = File(root, "new")
        private val sourceBody = File(oldDir, oldChapter.getFileName()).apply { writeText(BODY) }
        private val sourceMarker = marker(sourceBody)
        private val sourceImage = File(oldDir, "images/shared.jpg")
        val targetBody = File(newDir, newChapter.getFileName())
        val targetMarker = marker(targetBody)
        val targetImage = File(newDir, "images/shared.jpg")

        init {
            if (withMarker) sourceMarker.writeText(MARKER)
            if (withImage) {
                check(sourceImage.parentFile!!.mkdir())
                sourceImage.writeText(IMAGE)
            }
        }

        fun migrate(): Int = SourceChangeCacheMigrator.migrateFiles(
            oldDir = oldDir,
            newDir = newDir,
            cachedChapters = listOf(SourceChangeCacheMigrator.CachedChapter(oldChapter, 0, sourceBody.name)),
            newChapters = listOf(newChapter),
            mode = SourceChangeCacheMigrator.MODE_TITLE,
        )

        fun assertSourceIntact() {
            assertEquals(BODY, sourceBody.readText())
            if (withMarker) assertEquals(MARKER, sourceMarker.readText())
            if (withImage) assertEquals(IMAGE, sourceImage.readText())
        }

        fun assertPublished() {
            val entry = requireNotNull(ManagedChapterCache.read(newDir, ManagedChapterCache.Kind.TEXT, targetBody.name))
            assertEquals(BODY, entry.file.readText())
            assertEquals(withMarker, entry.nrPresent)
            assertFalse("迁移不能创建传统目标正文", targetBody.exists())
            assertFalse("标记应随完整正文提交", targetMarker.exists())
            if (withImage) {
                val image = requireNotNull(ManagedChapterCache.read(newDir, ManagedChapterCache.Kind.IMAGE, targetImage.name))
                assertEquals(IMAGE, image.file.readText())
                assertFalse(targetImage.exists())
            }
        }

        private fun marker(body: File) = File(body.parentFile, body.name.substringBeforeLast('.') + ".nr")
    }

    private companion object {
        const val BODY = "离线正文:仅用于隔离仪器探针"
        const val MARKER = "1"
        const val IMAGE = "isolated-image-bytes"
    }
}
