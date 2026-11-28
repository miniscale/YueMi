package io.legado.app.data

import io.legado.app.data.dao.BookmarkDao
import org.junit.Assert.assertTrue
import org.junit.Test

/** 防止漏编译 Room 生成类却仍通过普通业务单测；APK 完整性还需单独核验。 */
class RoomImplementationTest {
    @Test
    fun databaseAndBookmarkDaoImplementationsExistOnRuntimeClasspath() {
        listOf(AppDatabase::class.java, BookmarkDao::class.java).forEach { contract ->
            val name = "${contract.name}_Impl"
            // 只检查可加载性，不初始化真实数据库或 Android 环境。
            val implementation = Class.forName(name, false, javaClass.classLoader)
            assertTrue(
                "Incorrect generated implementation: $name",
                contract.isAssignableFrom(implementation)
            )
        }
    }
}
