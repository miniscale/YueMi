package io.legado.app.help.config

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.core.Observable
import io.legado.app.constant.EventBus
import io.legado.app.constant.PreferKey
import io.legado.app.model.ImageProvider
import io.legado.app.utils.GSON
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File
import java.io.IOException

/** 真实包文件和管理器调用；仅替换 Android 偏好、位图缓存及总线出口，无需管理页收集事件。 */
class BubblePackageManagerRefreshTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val manager = BubblePackageManager
    private val context = mockk<Context>(relaxed = true)
    private val preferences = mockk<SharedPreferences>(relaxed = true)
    private val editor = mockk<SharedPreferences.Editor>()
    private val notifications = mockk<Observable<ArrayList<Int>>>()
    private var persistedDirName = BubblePackageManager.BUILTIN_DIR_NAME
    private var pendingDirName: String? = null
    private var atRefresh: () -> Unit = {}

    @Before
    fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getString(any(), any()) } answers {
            if (firstArg<String>() == PreferKey.paragraphBubblePackage) persistedDirName else secondArg()
        }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.edit() } returns editor
        every { editor.putString(PreferKey.paragraphBubblePackage, any()) } answers {
            pendingDirName = secondArg()
            editor
        }
        // 与 SharedPreferences.edit 的 apply 边界同步：写入后读取才看到新激活包。
        every { editor.apply() } answers { persistedDirName = requireNotNull(pendingDirName) }

        mockkObject(AppConfig)
        every { AppConfig.bitmapCacheSize } returns 50
        mockkObject(manager, ImageProvider)
        every { manager.rootDir } returns folder.root
        every { manager.builtinConfig() } returns BubblePackageManager.Config(
            name = "builtin",
            dirName = BubblePackageManager.BUILTIN_DIR_NAME,
        )
        manager.invalidateCurrentEntry()
        clearMocks(manager, answers = false)
        every { ImageProvider.clear() } answers { atRefresh() }
        // postEvent 是 inline reified，拦截其最终出口，不启动 Android LiveData/Handler。
        mockkStatic(LiveEventBus::class)
        every { LiveEventBus.get<ArrayList<Int>>(EventBus.UP_CONFIG) } returns notifications
        every { notifications.post(any()) } answers { atRefresh() }
    }

    @After
    fun tearDown() {
        manager.invalidateCurrentEntry()
        unmockkObject(manager, ImageProvider, AppConfig)
        unmockkStatic(LiveEventBus::class)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test
    fun `应用包在偏好写入和缓存失效后独立通知阅读页`() {
        val entry = localEntry("selected")
        manager.currentEntry()
        atRefresh = {
            assertEquals(entry.dirName, persistedDirName)
            assertEquals(entry.dirName, manager.currentEntry().dirName)
        }

        manager.apply(entry)

        verifyRefresh()
        verifyOrder {
            editor.apply()
            manager.invalidateCurrentEntry()
            ImageProvider.clear()
        }
    }

    @Test
    fun `更新活动包在文件写入和缓存失效后只通知一次`() {
        val entry = localEntry("active")
        persistedDirName = entry.dirName
        assertEquals("active", manager.currentEntry().config.name)
        atRefresh = {
            assertEquals("updated", readConfig(entry).name)
            assertEquals("updated", manager.currentEntry().config.name)
        }

        val saved = manager.addOrUpdate(entry.config.copy(name = "updated"), entry)

        assertEquals("updated", saved.config.name)
        verifyRefresh()
    }

    @Test
    fun `新增包和更新非活动包不清图片缓存也不通知阅读页`() {
        val active = localEntry("active")
        val inactive = localEntry("inactive")
        persistedDirName = active.dirName

        val added = manager.addOrUpdate(BubblePackageManager.Config(name = "new"))
        manager.addOrUpdate(inactive.config.copy(name = "updated"), inactive)

        assertEquals("new", readConfig(added).name)
        assertEquals("updated", readConfig(inactive).name)
        assertEquals(active.dirName, manager.activeDirName())
        verifyNoRefresh()
    }

    @Test
    fun `删除活动包在删除文件并回内置和缓存失效后通知阅读页`() {
        val entry = localEntry("active")
        persistedDirName = entry.dirName
        manager.currentEntry()
        atRefresh = {
            assertFalse(requireNotNull(entry.localDir).exists())
            assertEquals(BubblePackageManager.BUILTIN_DIR_NAME, persistedDirName)
            assertEquals(BubblePackageManager.Source.BUILTIN, manager.currentEntry().source)
        }

        manager.deleteLocal(entry)

        verifyRefresh()
        verifyOrder {
            editor.apply()
            manager.invalidateCurrentEntry()
            ImageProvider.clear()
        }
    }

    @Test
    fun `删除非活动包或内置包不通知阅读页`() {
        val active = localEntry("active")
        val inactive = localEntry("inactive")
        persistedDirName = active.dirName

        manager.deleteLocal(inactive)
        manager.deleteLocal(manager.builtinEntry())

        assertFalse(requireNotNull(inactive.localDir).exists())
        assertTrue(requireNotNull(active.localDir).isDirectory)
        assertEquals(active.dirName, manager.currentEntry().dirName)
        verifyNoRefresh()
    }

    @Test
    fun `置顶活动包只更新排序不通知阅读页`() {
        val entry = localEntry("active")
        persistedDirName = entry.dirName
        manager.currentEntry()

        manager.toTop(listOf(entry))

        assertTrue(readConfig(entry).updatedAt > 1L)
        assertEquals(readConfig(entry).updatedAt, manager.currentEntry().config.updatedAt)
        verifyNoRefresh()
    }

    @Test
    fun `应用包偏好写入失败不通知阅读页`() {
        val entry = localEntry("selected")
        val cached = manager.currentEntry()
        every { editor.apply() } throws IllegalStateException("preference write failed")

        assertThrows(IllegalStateException::class.java) { manager.apply(entry) }

        assertEquals(BubblePackageManager.BUILTIN_DIR_NAME, manager.activeDirName())
        assertSame(cached, manager.currentEntry())
        verifyNoRefresh()
    }

    @Test
    fun `更新活动包文件写入失败不失效原缓存也不通知阅读页`() {
        val entry = localEntry("active")
        persistedDirName = entry.dirName
        val cached = manager.currentEntry()
        every { manager.rootDir } returns folder.newFile("blocked")

        assertThrows(IOException::class.java) {
            manager.addOrUpdate(entry.config.copy(name = "updated"), entry)
        }

        assertEquals("active", readConfig(entry).name)
        assertSame(cached, manager.currentEntry())
        verifyNoRefresh()
    }

    private fun localEntry(dirName: String): BubblePackageManager.Entry {
        val config = BubblePackageManager.Config(
            name = dirName,
            dirName = dirName,
            svgTemplate = "<svg/>",
            updatedAt = 1L,
        )
        val dir = folder.newFolder(dirName)
        File(dir, "bubble.json").writeText(GSON.toJson(config))
        return BubblePackageManager.Entry(config, BubblePackageManager.Source.LOCAL, dirName, dir)
    }

    private fun readConfig(entry: BubblePackageManager.Entry): BubblePackageManager.Config =
        GSON.fromJson(File(entry.localDir, "bubble.json").readText(), BubblePackageManager.Config::class.java)

    private fun verifyRefresh() {
        verify(exactly = 1) { ImageProvider.clear() }
        verify(exactly = 1) { notifications.post(any()) }
        verifyOrder {
            manager.invalidateCurrentEntry()
            ImageProvider.clear()
            notifications.post(arrayListOf(5))
        }
    }

    private fun verifyNoRefresh() {
        verify(exactly = 0) { ImageProvider.clear() }
        verify(exactly = 0) { notifications.post(any()) }
    }
}
