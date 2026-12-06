package io.legado.app.data.dao

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图片写入失败时，新增分组必须一起回滚。 */
class CoverGalleryImportTransactionTest {
    @Test
    fun imageInsertFailureDoesNotPublishPartialGroup() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
        ).build()
        try {
            val dao = database.coverGalleryDao
            dao.importGroup("原图集", listOf("original.png"))
            database.openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER fail_cover BEFORE INSERT ON cover_gallery_images " +
                    "WHEN NEW.path = 'fail.png' BEGIN SELECT RAISE(ABORT, 'injected'); END"
            )
            var failed = false
            try { dao.importGroup("失败图集", listOf("first.png", "fail.png")) }
            catch (_: Exception) { failed = true }
            assertTrue(failed)
            assertEquals(listOf("原图集"), dao.allGroups.map { it.name })
            assertEquals(listOf("original.png"), dao.allImages.map { it.path })
        } finally {
            database.close()
        }
    }
}
