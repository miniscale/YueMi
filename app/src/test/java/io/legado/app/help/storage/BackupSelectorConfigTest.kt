package io.legado.app.help.storage

import android.content.Context
import io.legado.app.help.config.ReadBookConfig
import io.legado.app.utils.GSON
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx

class BackupSelectorConfigTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var originalSelections: Map<BackupSelectorConfig.Scope, Set<String>>

    @Before fun setUp() {
        val context = mockk<Context>()
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.filesDir } returns folder.root
        originalSelections = BackupSelectorConfig.Scope.values().associateWith {
            BackupSelectorConfig.getSelectedKeys(it)
        }
        BackupSelectorConfig.Scope.values().forEach { BackupSelectorConfig.selectAll(it) }
    }

    @After fun tearDown() {
        originalSelections.forEach { (scope, keys) -> BackupSelectorConfig.setSelectedKeys(keys, scope) }
        unmockkAll()
    }

    @Test fun sharedReadingSelectionUsesExporterFileNameAndKeepsLegacyKey() {
        for (scope in BackupSelectorConfig.Scope.values()) {
            val selected = BackupSelectorConfig.getSelectedFileNames(scope)
            assertTrue(selected.contains(ReadBookConfig.configFileName))
            assertTrue(selected.contains(ReadBookConfig.shareConfigFileName))
            assertFalse(selected.contains("readShareConfig.json"))

            BackupSelectorConfig.setSelected("readShareConfig", false, scope)
            val remaining = BackupSelectorConfig.getSelectedFileNames(scope)
            assertFalse(remaining.contains(ReadBookConfig.shareConfigFileName))
            assertTrue(remaining.contains(ReadBookConfig.configFileName))
            BackupSelectorConfig.setSelected("readShareConfig", true, scope)
        }

        BackupSelectorConfig.setSelected("readShareConfig", false, BackupSelectorConfig.Scope.Local)
        assertTrue(BackupSelectorConfig.getSelectedFileNames(BackupSelectorConfig.Scope.WebDav)
            .contains(ReadBookConfig.shareConfigFileName))
    }

    @Test fun selectedReadingSettingsSurviveExportAndJsonRestoreForBothScopes() = runTest {
        val config = ReadBookConfig.Config(
            textSize = 25,
            pageAnim = 2,
            letterSpacing = 0.06f,
            lineSpacingExtra = 10,
            paragraphSpacing = 20,
        )
        val readingNames = setOf(ReadBookConfig.configFileName, ReadBookConfig.shareConfigFileName)
        // 保留真实导出项的文件名，仅注入配置值，避免单元测试依赖 Android 阅读环境。
        val definitions = BackupItemCatalog.items.filter { it.fileName in readingNames }.map { item ->
            item.copy(readValue = {
                if (item.fileName == ReadBookConfig.configFileName) listOf(config) else config
            })
        }
        assertEquals(2, definitions.size)
        for (scope in BackupSelectorConfig.Scope.values()) {
            BackupSelectorConfig.setSelectedKeys(setOf("readConfig", "readShareConfig"), scope)
            val target = folder.newFolder(scope.key)
            BackupItemCatalog.stageItems(
                definitions,
                BackupSelectorConfig.getSelectedFileNames(scope),
                target.path,
                null,
                false,
            )
            val sharedFile = target.resolve(ReadBookConfig.shareConfigFileName)
            val stylesFile = target.resolve(ReadBookConfig.configFileName)
            assertTrue("Shared reading settings must be exported for $scope", sharedFile.isFile)
            assertTrue("Reading styles must be exported for $scope", stylesFile.isFile)
            assertEquals(config, GSON.fromJson(sharedFile.readText(), ReadBookConfig.Config::class.java))
            assertEquals(listOf(config), GSON.fromJson(stylesFile.readText(), Array<ReadBookConfig.Config>::class.java).toList())
        }
    }
}
