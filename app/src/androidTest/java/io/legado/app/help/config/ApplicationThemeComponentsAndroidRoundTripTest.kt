package io.legado.app.help.config

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.constant.PreferKey
import io.legado.app.model.ParagraphBubbleTemplate
import io.legado.app.utils.GSON
import io.legado.app.utils.SvgUtils
import io.legado.app.utils.getPrefString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Exercises production ZIP APIs on Android without applying a bubble or card style. */
@RunWith(AndroidJUnit4::class)
class ApplicationThemeComponentsAndroidRoundTripTest {
    @Test
    fun packUnpackPreviewKeepsReferencesAndLeavesActiveStateUnchanged() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val work = File(context.cacheDir, "theme-component-roundtrip-${UUID.randomUUID()}")
        check(work.mkdirs())
        // current() performs first-use migration; take the baseline before the operation under test.
        val beforeCard = NativeReviewCardSettings.current()
        check(NativeReviewCardSettings.loadError() == null)
        val beforeActive = BubblePackageManager.activeDirName()
        val beforeBubblePref = context.getPrefString(PreferKey.paragraphBubblePackage)
        val beforeLibrary = BubblePackageManager.loadEntries().map { it.dirName }.toSet()
        val ownedAssetDirs = linkedSetOf<File>()
        try {
            val paths = listOf("icon.png", "small-icon.png", "audio.png", "href")
            val sourceAssets = paths.associateWith { path ->
                File(work, path).apply { writeBytes(ONE_PIXEL_PNG) }.absolutePath
            }
            val sourceSvg = """
                <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="100" height="100" viewBox="0 0 100 100">
                  <image href="icon.png" x="0" y="0" width="40" height="40"/>
                  <image xlink:href="small-icon.png" x="40" y="0" width="40" height="40"/>
                  <image href="href" x="0" y="40" width="40" height="40"/>
                  <text x="0" y="95" font-size="4">icon.png small-icon.png href</text>
                </svg>
            """.trimIndent()
            val sourceAudio = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 16">
                  <image href="audio.png" x="0" y="0" width="32" height="16"/>
                </svg>
            """.trimIndent()
            val bubble = ApplicationThemeComponents.Bubble(
                config = BubblePackageManager.Config(
                    name = "round-trip",
                    dirName = "source",
                    svgTemplate = sourceSvg,
                    sizeScale = 1.25f,
                    dayNormalColor = "#808080",
                    dayEmphasisColor = "#ff0000",
                    nightNormalColor = "#eeeeee",
                    nightEmphasisColor = "#00ff00",
                    audioBadgeSvgTemplate = sourceAudio,
                ),
                assets = sourceAssets,
            )
            val zipPath = File(work, "round-trip.zip")
            val packed = ZipOutputStream(zipPath.outputStream()).use { zip ->
                ApplicationThemeComponents.pack(zip, bubble).also { payload ->
                    zip.putNextEntry(ZipEntry("bubble-component.json"))
                    zip.write(GSON.toJson(payload).toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
            }
            val expectedPaths = setOf(
                "bubble/assets/0.png", "bubble/assets/1.png",
                "bubble/assets/2.png", "bubble/assets/3.bin",
            )
            assertEquals(expectedPaths, packed.assets.keys)
            assertEquals(expectedPaths, packed.assets.values.toSet())
            assertTrue(packed.config.svgTemplate.contains("href=\"bubble/assets/0.png\""))
            assertTrue(packed.config.svgTemplate.contains("xlink:href=\"bubble/assets/1.png\""))
            assertTrue("an asset named href must not corrupt the attribute name", packed.config.svgTemplate.contains("href=\"bubble/assets/3.bin\""))
            assertTrue(packed.config.audioBadgeSvgTemplate.orEmpty().contains("href=\"bubble/assets/2.png\""))
            assertTrue("only attribute values may change", packed.config.svgTemplate.contains(">icon.png small-icon.png href</text>"))
            assertFalse(GSON.toJson(packed).contains(work.absolutePath))
            assertFalse(packed.config.svgTemplate.contains("href=\"icon.png\""))
            assertFalse(packed.config.svgTemplate.contains("href=\"small-icon.png\""))
            assertFalse(packed.config.svgTemplate.contains("href=\"href\""))

            val unpacked = ZipFile(zipPath).use { zip ->
                val decoded = zip.getInputStream(requireNotNull(zip.getEntry("bubble-component.json")))
                    .bufferedReader(Charsets.UTF_8).use {
                        GSON.fromJson(it, ApplicationThemeComponents.Bubble::class.java)
                    }
                assertEquals(packed, decoded)
                decoded.assets.values.forEach { path ->
                    val entry = zip.getEntry(path)
                    assertNotNull("manifest asset must exist in ZIP: $path", entry)
                    zip.getInputStream(requireNotNull(entry)).use { assertTrue(it.readBytes().contentEquals(ONE_PIXEL_PNG)) }
                }
                val staging = File(work, "unpacked").apply { check(mkdirs()) }
                ApplicationThemeComponents.unpack(zip, staging, decoded).also { restored ->
                    restored.assets.values.forEach { ownedAssetDirs += requireNotNull(File(it).parentFile) }
                }
            }
            assertEquals(expectedPaths, unpacked.assets.keys)
            assertEquals(bubble.config.sizeScale, unpacked.config.sizeScale)
            assertEquals(bubble.config.dayNormalColor, unpacked.config.dayNormalColor)
            assertEquals(bubble.config.dayEmphasisColor, unpacked.config.dayEmphasisColor)
            assertEquals(bubble.config.nightNormalColor, unpacked.config.nightNormalColor)
            assertEquals(bubble.config.nightEmphasisColor, unpacked.config.nightEmphasisColor)
            unpacked.assets.values.forEach { path ->
                assertTrue("resources must survive import staging cleanup", File(path).canonicalPath.startsWith(context.filesDir.canonicalPath + File.separator))
            }
            File(work, "unpacked").deleteRecursively()
            sourceAssets.values.forEach { File(it).delete() }
            val preview = ApplicationThemeComponents.previewConfig(unpacked)
            val previewSvg = preview.svgTemplate
            val previewAudio = preview.audioBadgeSvgTemplate.orEmpty()
            assertEquals(3, Regex("data:image/png;base64,").findAll(previewSvg).count())
            assertEquals(1, Regex("data:image/png;base64,").findAll(previewAudio).count())
            assertFalse(previewSvg.contains("bubble/assets/"))
            assertFalse(previewAudio.contains("bubble/assets/"))
            listOf(previewSvg, previewAudio).forEach { svg ->
                assertFalse(svg.contains(context.filesDir.absolutePath))
                assertFalse(svg.contains(work.absolutePath))
                assertFalse(svg.contains("file:"))
            }
            assertTrue(previewSvg.contains(">icon.png small-icon.png href</text>"))
            val rendered = ParagraphBubbleTemplate.render(
                previewSvg, "12", "#808080", "♪", audioBadgeSvgTemplate = preview.audioBadgeSvgTemplate,
            )
            val bitmap = requireNotNull(SvgUtils.createBitmap(ByteArrayInputStream(rendered.toByteArray()), 100, 100))
            try {
                // The audio badge intentionally masks the top-right; sample each PNG outside it.
                // Opaque magenta still proves AndroidSVG decoded the actual inline resources.
                assertEquals(Color.MAGENTA, bitmap.getPixel(bitmap.width / 5, bitmap.height / 5))
                assertEquals(Color.MAGENTA, bitmap.getPixel(bitmap.width / 2, bitmap.height / 5))
                assertEquals(Color.MAGENTA, bitmap.getPixel(bitmap.width / 5, bitmap.height * 3 / 5))
            } finally { bitmap.recycle() }

            assertEquals(beforeActive, BubblePackageManager.activeDirName())
            assertEquals(beforeBubblePref, context.getPrefString(PreferKey.paragraphBubblePackage))
            assertEquals(beforeLibrary, BubblePackageManager.loadEntries().map { it.dirName }.toSet())
            assertEquals("the entire SSOT (including personal preferences) must remain unchanged", beforeCard, NativeReviewCardSettings.current())
        } finally {
            ownedAssetDirs.forEach { dir ->
                // Never remove a library or another test's directory.
                if (dir.parentFile?.canonicalFile == File(context.filesDir, "applicationThemeComponents").canonicalFile) dir.deleteRecursively()
            }
            work.deleteRecursively()
        }
    }

    private companion object {
        val ONE_PIXEL_PNG: ByteArray
            get() {
                val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                return try {
                    bitmap.eraseColor(Color.MAGENTA)
                    java.io.ByteArrayOutputStream().use { out ->
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                        out.toByteArray()
                    }
                } finally { bitmap.recycle() }
            }
    }
}
