package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThemeAssetFilesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun normalizedReferenceKeepsSharedBackground() {
        val day = temp.newFolder("day")
        val night = temp.newFolder("night")
        val image = File(day, "image.jpg").apply { writeText("image") }
        val removed = ThemeAssetFiles.Background(image.path, false)
        val refs = listOf(ThemeAssetFiles.Background(File(day, "./image.jpg").path, true))
        assertTrue(ThemeAssetFiles.orphanBackgrounds(removed, refs, day, night) { "cached" }.isEmpty())
        assertEquals(listOf(image.canonicalFile), ThemeAssetFiles.orphanBackgrounds(removed, emptyList(), day, night) { "cached" })
    }

    @Test fun externalAndTraversalPathsCannotBecomeDeletionTargets() {
        val day = temp.newFolder("day")
        val night = temp.newFolder("night")
        val external = temp.newFile("photo.jpg")
        for (path in listOf(external.path, File(day, "../photo.jpg").path)) {
            assertTrue(ThemeAssetFiles.orphanBackgrounds(ThemeAssetFiles.Background(path, false), emptyList(), day, night) { "cached" }.isEmpty())
        }
    }

    @Test fun onlineCacheAndFileNameReferencesResolveToSameManagedFile() {
        val day = temp.newFolder("day")
        val night = temp.newFolder("night")
        val image = File(day, "cached.jpg").apply { writeText("image") }
        val removed = ThemeAssetFiles.Background("https://example.com/a", false)
        val refs = listOf(ThemeAssetFiles.Background("cached.jpg", false))
        assertTrue(ThemeAssetFiles.orphanBackgrounds(removed, refs, day, night) { "cached.jpg" }.isEmpty())
        assertEquals(listOf(image.canonicalFile), ThemeAssetFiles.orphanBackgrounds(removed, emptyList(), day, night) { "cached.jpg" })
    }

    @Test fun malformedBackgroundPathsKeepFilesInsteadOfFailingCleanup() {
        val day = temp.newFolder("day")
        val night = temp.newFolder("night")
        val image = File(day, "image.jpg").apply { writeText("image") }
        val invalid = ThemeAssetFiles.Background("bad\u0000path", false)
        assertTrue(ThemeAssetFiles.orphanBackgrounds(invalid, emptyList(), day, night) { "cached" }.isEmpty())
        assertTrue(ThemeAssetFiles.orphanBackgrounds(
            ThemeAssetFiles.Background(image.path, false), listOf(invalid), day, night,
        ) { "cached" }.isEmpty())
        assertTrue(image.isFile)
    }

    @Test fun componentDirectoriesRejectTraversalAndMalformedIds() {
        val root = temp.newFolder("icons")
        for (id in listOf("", ".", "..", "../outside", "nested/child", "nested\\child", "bad\u0000id")) {
            assertNull(ThemeAssetFiles.componentDirectory(root, id))
        }
        assertEquals(File(root, "valid").canonicalFile, ThemeAssetFiles.componentDirectory(root, "valid"))
    }

    @Test fun actualIconPathsFindImportedDirectoryAndRespectSharedReferences() {
        val root = temp.newFolder("icons")
        val directory = File(root, "import-directory").apply { mkdirs() }
        val icon = File(directory, "home.png").apply { writeText("icon") }
        assertEquals(listOf(directory.canonicalFile), ThemeAssetFiles.orphanComponentDirectories(
            root, listOf("different-config-id"), listOf(icon.path), emptyList(), emptyList(),
        ))
        assertTrue(ThemeAssetFiles.orphanComponentDirectories(
            root, listOf("different-config-id"), listOf(icon.path), emptyList(), listOf(File(directory, "./home.png").path),
        ).isEmpty())
        assertTrue(ThemeAssetFiles.orphanComponentDirectories(
            root, listOf("different-config-id"), listOf(icon.path), listOf(directory.name), emptyList(),
        ).isEmpty())
    }

    @Test fun componentCleanupRejectsExternalTargetsAndKeepsUncertainReferences() {
        val root = temp.newFolder("icons")
        val directory = File(root, "owned").apply { mkdirs() }
        val icon = File(directory, "home.png").apply { writeText("icon") }
        val external = temp.newFolder("outside")
        val externalIcon = File(external, "photo.png").apply { writeText("icon") }
        assertTrue(ThemeAssetFiles.orphanComponentDirectories(
            root, listOf("../outside"), listOf(externalIcon.path), emptyList(), emptyList(),
        ).isEmpty())
        assertTrue(ThemeAssetFiles.orphanComponentDirectories(
            root, listOf("owned"), listOf(icon.path), emptyList(), listOf("bad\u0000path"),
        ).isEmpty())
    }
}
