package io.legado.app.help.config

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.constant.PreferKey
import io.legado.app.help.DefaultData
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject
import io.legado.app.utils.getPrefInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import splitties.init.appCtx

/** 同时检查文本/漫画选择与偏好值，避免 getter 的回退掩盖无效索引。 */
@RunWith(AndroidJUnit4::class)
class ReadBookConfigDeleteTest {
    @Test
    fun deletingFirstMiddleAndLastRemapsBothModes() {
        for (comic in listOf(false, true)) {
            assertDeletion(comic, read = 0, manga = 0, expectedRead = 0, expectedManga = 0)
            assertDeletion(comic, read = 3, manga = 3, expectedRead = 2, expectedManga = 2)
            assertDeletion(comic, read = 6, manga = 6, expectedRead = 5, expectedManga = 5)
        }
    }

    @Test
    fun deletingWithDifferentModeSelectionsKeepsUnaffectedSelection() {
        assertDeletion(false, read = 0, manga = 4, expectedRead = 0, expectedManga = 3)
        assertDeletion(true, read = 4, manga = 0, expectedRead = 3, expectedManga = 0)
        assertDeletion(false, read = 3, manga = 1, expectedRead = 2, expectedManga = 1)
        assertDeletion(true, read = 1, manga = 3, expectedRead = 1, expectedManga = 2)
        assertDeletion(false, read = 6, manga = 2, expectedRead = 5, expectedManga = 2)
        assertDeletion(true, read = 2, manga = 6, expectedRead = 2, expectedManga = 5)
    }

    @Test
    fun deletingFirstAcceptsImportedResultAndDefaultPreset() {
        for (comic in listOf(false, true)) {
            withRestoredConfig {
                ReadBookConfig.configList.clear()
                ReadBookConfig.configList.addAll(
                    List(6) { ReadBookConfig.Config(name = "fixture-$it") }
                )
                ReadBookConfig.readStyleSelect = 0
                ReadBookConfig.comicStyleSelect = 0
                ReadBookConfig.isComic = comic
                assertTrue(ReadBookConfig.deleteDur())
                assertEquals(5, ReadBookConfig.configList.size)

                // 对应私有导入入口的 onSuccess；使用 import 中相同的 Config 反序列化。
                val json = GSON.toJson(ReadBookConfig.Config(name = "imported"))
                val imported = GSON.fromJsonObject<ReadBookConfig.Config>(json).getOrThrow()
                ReadBookConfig.durConfig = imported
                assertSame(imported, ReadBookConfig.configList[0])
                assertSame(imported, ReadBookConfig.durConfig)
                assertSelections(0, 0)

                // 与 BgTextConfigDialog 的恢复预设回调采用同一数据来源和复制方式。
                val preset = DefaultData.readConfigs.first().copy()
                ReadBookConfig.durConfig = preset
                assertSame(preset, ReadBookConfig.configList[0])
                assertSame(preset, ReadBookConfig.durConfig)
                assertSelections(0, 0)
            }
        }
    }

    @Test
    fun fiveRemainingConfigsCannotBeDeleted() = withRestoredConfig {
        val configs = List(5) { ReadBookConfig.Config(name = "fixture-$it") }
        ReadBookConfig.configList.clear()
        ReadBookConfig.configList.addAll(configs)
        ReadBookConfig.readStyleSelect = 0
        ReadBookConfig.comicStyleSelect = 4
        assertFalse(ReadBookConfig.deleteDur())
        assertEquals(configs, ReadBookConfig.configList)
        assertSelections(0, 4)
    }

    private fun assertDeletion(
        comic: Boolean,
        read: Int,
        manga: Int,
        expectedRead: Int,
        expectedManga: Int
    ) = withRestoredConfig {
        val configs = List(7) { ReadBookConfig.Config(name = "fixture-$it") }
        ReadBookConfig.configList.clear()
        ReadBookConfig.configList.addAll(configs)
        ReadBookConfig.readStyleSelect = read
        ReadBookConfig.comicStyleSelect = manga
        ReadBookConfig.isComic = comic
        val removed = if (comic) manga else read

        assertTrue(ReadBookConfig.deleteDur())
        val expected = configs.filterIndexed { index, _ -> index != removed }
        assertEquals(expected, ReadBookConfig.configList)
        assertSelections(expectedRead, expectedManga)
        for (mode in listOf(false, true)) {
            ReadBookConfig.isComic = mode
            val selected = if (mode) expectedManga else expectedRead
            assertSame(ReadBookConfig.configList[selected], ReadBookConfig.durConfig)
            val replacement = ReadBookConfig.Config(name = "replacement-$mode")
            ReadBookConfig.durConfig = replacement
            assertSame(replacement, ReadBookConfig.configList[selected])
        }
    }

    private fun assertSelections(read: Int, manga: Int) {
        assertEquals(read, ReadBookConfig.readStyleSelect)
        assertEquals(manga, ReadBookConfig.comicStyleSelect)
        // 直接从偏好存储重读，不能只验证单例中的字段。
        assertEquals(read, appCtx.getPrefInt(PreferKey.readStyleSelect))
        assertEquals(manga, appCtx.getPrefInt(PreferKey.comicStyleSelect))
    }

    private fun withRestoredConfig(block: () -> Unit) {
        val configs = ReadBookConfig.configList.toList()
        val read = ReadBookConfig.readStyleSelect
        val manga = ReadBookConfig.comicStyleSelect
        val comic = ReadBookConfig.isComic
        val shareLayout = ReadBookConfig.shareLayout
        try {
            ReadBookConfig.shareLayout = false
            block()
        } finally {
            ReadBookConfig.configList.clear()
            ReadBookConfig.configList.addAll(configs)
            ReadBookConfig.readStyleSelect = read
            ReadBookConfig.comicStyleSelect = manga
            ReadBookConfig.isComic = comic
            ReadBookConfig.shareLayout = shareLayout
        }
    }
}
