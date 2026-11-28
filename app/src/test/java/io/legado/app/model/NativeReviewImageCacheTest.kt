package io.legado.app.model

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NativeReviewImageCacheTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun `style changes replace one image and matching styles reuse it`() = runTest {
        val image = File(temporaryFolder.root, "card.png")
        var writes = 0
        suspend fun save(style: String) = NativeReviewImageCache.write(image, style) {
            writes++
            it.writeText(style)
        }
        save("day-16sp")
        save("day-16sp")
        assertEquals(1, writes)
        save("night-24sp")
        assertEquals("night-24sp", image.readText())
        save("day-16sp")
        assertEquals(3, writes)
        assertEquals(2, temporaryFolder.root.listFiles()!!.size)
    }

    @Test
    fun `failed render leaves previous complete image and fingerprint unchanged`() = runTest {
        val image = File(temporaryFolder.root, "card.png")
        NativeReviewImageCache.write(image, "old") { it.writeText("old image") }
        try {
            NativeReviewImageCache.write(image, "new") {
                it.writeText("partial")
                error("render failed")
            }
            throw AssertionError("Expected failed render")
        } catch (_: IllegalStateException) { }
        NativeReviewImageCache.write(image, "old") { throw AssertionError("Old image should remain cached") }
        assertEquals("old image", image.readText())
        assertEquals(2, temporaryFolder.root.listFiles()!!.size)
    }
}
