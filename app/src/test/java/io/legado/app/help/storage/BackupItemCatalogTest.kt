package io.legado.app.help.storage

import io.legado.app.utils.GSON
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class BackupItemCatalogTest {
    private fun readValues(json: String): List<String> =
        GSON.fromJson(json, Array<String>::class.java).toList()

    @Test fun stagingPreservesEntryEmptyListPolicyAndSelection() = runTest {
        val dir = Files.createTempDirectory("backup-catalog").toFile()
        try {
            BackupItemCatalog.writeList(emptyList(), "empty.json", dir.path, false)
            assertFalse(dir.resolve("empty.json").exists())
            BackupItemCatalog.writeList(emptyList(), "empty.json", dir.path, true)
            assertEquals("[]", dir.resolve("empty.json").readText())
            BackupItemCatalog.writeList(listOf("value"), "data.json", dir.path, false)
            assertEquals(listOf("value"), readValues(dir.resolve("data.json").readText()))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun bothEntryModesUseSameSelectedExporterAndSensitiveEncoding() = runTest {
        val dir = Files.createTempDirectory("backup-shared").toFile()
        val definitions = listOf(
            BackupItemCatalog.Item("data.json", "数据", "测试数据", readList = { listOf("value") }) { 1 },
            BackupItemCatalog.Item("servers.json", "服务器", "敏感数据", readList = { listOf("secret") }) { 1 },
            BackupItemCatalog.Item("omitted.json", "不选", "不能读取", readList = { error("unselected") }) { 0 },
        )
        try {
            for (emitEmpty in listOf(false, true)) {
                val target = dir.resolve(emitEmpty.toString())
                BackupItemCatalog.stageItems(definitions, listOf("data.json", "servers.json"), target.path, "password", emitEmpty)
                assertEquals(listOf("value"), readValues(target.resolve("data.json").readText()))
                assertEquals(listOf("secret"), readValues(BackupAES("password").decryptStr(target.resolve("servers.json").readText())))
                assertFalse(target.resolve("omitted.json").exists())
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun cancellationPreventsNextExport() = runTest {
        val cancel = kotlinx.coroutines.CancellationException("cancel")
        val definition = BackupItemCatalog.Item("data.json", "数据", "测试数据", readList = { throw cancel }) { 0 }
        try {
            BackupItemCatalog.stageItems(listOf(definition), listOf("data.json"), "unused", null, false)
            fail("Cancellation must propagate")
        } catch (caught: kotlinx.coroutines.CancellationException) {
            assertSame(cancel, caught)
        }
    }

    @Test fun webSelectionAndPreviewComeFromExportableDescriptors() {
        val items = BackupItemCatalog.items
        assertEquals(items.size, items.map { it.fileName }.toSet().size)
        assertFalse(BackupItemCatalog.webFileNames.contains("sourceSub.json"))
        assertFalse(BackupItemCatalog.webFileNames.contains("homepage.json"))
        assertFalse(BackupItemCatalog.webFileNames.contains("runtimeSourceCache.json"))
        assertTrue(BackupItemCatalog.webFileNames.contains("servers.json"))
        assertTrue(BackupItemCatalog.webFileNames.contains("readRecordSession.json"))
        assertTrue(items.all { it.displayName.isNotBlank() && it.description.isNotBlank() })
    }
}
