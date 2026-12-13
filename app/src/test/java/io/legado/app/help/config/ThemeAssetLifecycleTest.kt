package io.legado.app.help.config

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.help.DefaultData
import io.legado.app.utils.FileUtils
import io.legado.app.utils.GSON
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.ClassRule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import splitties.init.appCtx
import java.io.File
import java.io.IOException

/** 运行真实管理器与磁盘清理，仅替换 Android 偏好和 assets 默认值。 */
class ThemeAssetLifecycleTest {

    companion object {
        @ClassRule
        @JvmField
        val folder = TemporaryFolder()

        private val context = mockk<Context>(relaxed = true)
        private val preferences = mockk<SharedPreferences>(relaxed = true)
        private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        private val values = HashMap<String, String?>()
        private val pending = HashMap<String, String?>()
        private var commitSucceeds = true
        private lateinit var files: File
        private lateinit var external: File

        @BeforeClass
        @JvmStatic
        fun prepareAndroidBoundary() {
            files = folder.newFolder("files")
            external = folder.newFolder("external")
            mockkStatic("splitties.init.AppCtxKt")
            every { appCtx } returns context
            every { context.filesDir } returns files
            every { context.getExternalFilesDir(null) } returns external
            every { context.getString(any()) } answers { "string-${firstArg<Int>()}" }
            mockkStatic(PreferenceManager::class)
            every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
            every { preferences.getString(any(), any()) } answers {
                values.getOrDefault(firstArg(), secondArg())
            }
            every { preferences.getInt(any(), any()) } answers { secondArg() }
            every { preferences.getBoolean(any(), any()) } answers { secondArg() }
            every { preferences.edit() } returns editor
            every { editor.putString(any(), any()) } answers {
                pending[firstArg()] = secondArg()
                editor
            }
            every { editor.apply() } answers { values.putAll(pending); pending.clear() }
            // Android 的 commit 失败也可能已经更新内存值，不能靠读回来判断落盘成功。
            every { editor.commit() } answers {
                values.putAll(pending)
                pending.clear()
                commitSucceeds
            }
            mockkStatic(Looper::class)
            every { Looper.getMainLooper() } returns mockk<Looper>()
            mockkConstructor(Handler::class, LruCache::class)
            mockkObject(DefaultData)
            every { DefaultData.themeConfigs } returns emptyList()
        }

        @AfterClass
        @JvmStatic
        fun restoreAndroidBoundary() {
            unmockkObject(DefaultData)
            unmockkConstructor(Handler::class, LruCache::class)
            unmockkStatic(Looper::class)
            unmockkStatic(PreferenceManager::class)
            unmockkStatic("splitties.init.AppCtxKt")
        }
    }

    @Before
    fun resetStorage() {
        files.listFiles()?.forEach { it.deleteRecursively() }
        external.listFiles()?.forEach { it.deleteRecursively() }
        values.clear()
        pending.clear()
        commitSucceeds = true
        File(files, ThemeConfig.configFileName).writeText("[]")
        ThemeConfig.configList.clear()
        saveApplications(emptyList())
    }

    @Test
    fun deletingAndSweepingBackgroundsPreservesCurrentAndSlotNormalizedSnapshots() = runBlocking {
        val current = image("${PreferKey.bgImage}/current.png")
        val snapshot = image("${PreferKey.bgImage}/snapshot.png")
        val library = image("${PreferKey.bgImage}/library.png")
        val orphan = image("${PreferKey.bgImage}/orphan.png")
        values[PreferKey.bgImage] = current.absolutePath
        saveApplications(listOf(ApplicationThemeManager.Config(
            id = "saved",
            // 旧导入数据可能把日间槽位里的标记写成夜间；真正应用时以槽位为准。
            dayTheme = theme("snapshot", snapshot.name, night = true),
        )))
        ThemeConfig.configList.addAll(listOf(
            theme("remove-current", current.name),
            theme("remove-snapshot", snapshot.absolutePath),
            theme("remove-shared", library.name),
            theme("remove-orphan", orphan.name),
            theme("keep-shared", library.absolutePath),
        ))

        repeat(4) { ThemeConfig.delConfig(0) }
        ThemeConfig.clearBg(context)

        assertTrue(current.isFile)
        assertTrue(snapshot.isFile)
        assertTrue(library.isFile)
        assertFalse(orphan.exists())
    }

    @Test
    fun deletingApplicationThemesTracksActualSharedIconDirectory() = runBlocking {
        val icon = image("navigationBarIcons/import-generated-dir/home.png")
        val first = navigation("first", icon)
        val second = navigation("second", icon)
        assertTrue(NavigationBarConfig.saveConfigs(context, listOf(first, second)))
        saveApplications(listOf(
            ApplicationThemeManager.Config(id = "first-app", dayBottomBarId = first.id),
            ApplicationThemeManager.Config(id = "second-app", dayBottomBarId = second.id),
        ))

        ApplicationThemeManager.deleteWithComponents(context, "first-app", navDelete())
        assertTrue(icon.isFile)
        assertFalse(NavigationBarConfig.loadConfigs(context).any { it.id == first.id })

        ApplicationThemeManager.deleteWithComponents(context, "second-app", navDelete())
        assertFalse(icon.parentFile!!.exists())
    }

    @Test
    fun otherApplicationThemeProtectsTheWholeNavigationComponent() = runBlocking {
        val icon = image("navigationBarIcons/shared/home.png")
        val nav = navigation("shared", icon)
        NavigationBarConfig.saveConfigs(context, listOf(nav))
        saveApplications(listOf(
            ApplicationThemeManager.Config(id = "removed", dayBottomBarId = nav.id),
            ApplicationThemeManager.Config(id = "kept", nightBottomBarId = nav.id),
        ))

        ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete())

        assertTrue(icon.isFile)
        assertTrue(NavigationBarConfig.loadConfigs(context).any { it.id == nav.id })
        assertEquals(listOf("kept"), ApplicationThemeManager.load().filterNot {
            ApplicationThemeManager.isBuiltin(it)
        }.map { it.id })
    }

    @Test
    fun currentlyActiveDayAndNightNavigationKeepTheirIcons() = runBlocking {
        val dayIcon = image("navigationBarIcons/active-day/home.png")
        val nightIcon = image("navigationBarIcons/active-night/home.png")
        val day = navigation("active-day", dayIcon)
        val night = navigation("active-night", nightIcon).copy(isNight = true)
        NavigationBarConfig.saveConfigs(context, listOf(day, night))
        NavigationBarConfig.setActiveId(context, false, day.id)
        NavigationBarConfig.setActiveId(context, true, night.id)
        saveApplications(listOf(ApplicationThemeManager.Config(
            id = "removed", dayBottomBarId = day.id, nightBottomBarId = night.id,
        )))

        ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete().copy(deleteNightBottomBar = true))

        assertTrue(dayIcon.isFile)
        assertTrue(nightIcon.isFile)
        assertTrue(NavigationBarConfig.loadConfigs(context).any { it.id == day.id })
        assertTrue(NavigationBarConfig.loadConfigs(context).any { it.id == night.id })
        assertFalse(ApplicationThemeManager.load().any { it.id == "removed" })
    }

    @Test
    fun failedNavigationCommitKeepsIconsEvenWhenPreferenceReadbackChanged() = runBlocking {
        val icon = image("navigationBarIcons/failed/home.png")
        val nav = navigation("failed", icon)
        NavigationBarConfig.saveConfigs(context, listOf(nav))
        saveApplications(listOf(ApplicationThemeManager.Config(id = "removed", dayBottomBarId = nav.id)))
        commitSucceeds = false

        val failure = runCatching {
            ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete())
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(ApplicationThemeManager.load().any { it.id == "removed" })
        assertTrue(NavigationBarConfig.loadConfigs(context).any { it.id == nav.id })
        assertTrue(icon.isFile)

        commitSucceeds = true
        ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete())
        assertFalse(ApplicationThemeManager.load().any { it.id == "removed" })
        assertFalse(NavigationBarConfig.loadConfigs(context).any { it.id == nav.id })
        assertFalse(icon.parentFile!!.exists())
    }

    @Test
    fun failedReadingThemeSaveKeepsApplicationThemeForRetry() = runBlocking {
        val background = image("${PreferKey.bgImage}/retry.png")
        val config = theme("retry", background.name)
        ThemeConfig.configList += config
        saveApplications(listOf(ApplicationThemeManager.Config(id = "removed", dayTheme = config)))
        val blocker = File(files, ThemeConfig.configFileName)
        assertTrue(blocker.delete())
        assertTrue(blocker.mkdir())
        blocker.resolve("block").writeText("x")

        // 保存前会递归删除旧路径；阻止这一步，才能稳定模拟写入目录导致的 IO 失败。
        mockkObject(FileUtils)
        every { FileUtils.delete(blocker.absolutePath, true) } returns false
        try {
            val failure = runCatching {
                ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete().copy(deleteDayTheme = true))
            }.exceptionOrNull()

            assertTrue(failure is IOException)
            assertTrue(ApplicationThemeManager.load().any { it.id == "removed" })
            assertTrue(ThemeConfig.configList.contains(config))
            assertTrue(background.isFile)
        } finally {
            unmockkObject(FileUtils)
        }

        assertTrue(blocker.deleteRecursively())
        ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete().copy(deleteDayTheme = true))
        assertFalse(ApplicationThemeManager.load().any { it.id == "removed" })
        assertFalse(background.exists())
    }

    @Test
    fun failedApplicationSaveDoesNotRemoveNavigationOrBackgrounds() = runBlocking {
        val background = image("${PreferKey.bgImage}/saved.png")
        val icon = image("navigationBarIcons/saved/home.png")
        val nav = navigation("saved", icon)
        NavigationBarConfig.saveConfigs(context, listOf(nav))
        val config = theme("saved", background.name)
        ThemeConfig.configList += config
        saveApplications(listOf(ApplicationThemeManager.Config(
            id = "removed", dayTheme = config, dayBottomBarId = nav.id,
        )))
        // 用已有非空目录阻止临时文件写入，不依赖宿主文件系统权限模型。
        File(files, "applicationThemes.json.tmp").apply { mkdirs(); resolve("block").writeText("x") }

        val failure = runCatching {
            ApplicationThemeManager.deleteWithComponents(context, "removed", navDelete().copy(deleteDayTheme = true))
        }.exceptionOrNull()

        assertTrue(failure is IOException)
        assertTrue(background.isFile)
        assertTrue(icon.isFile)
        assertTrue(ThemeConfig.configList.contains(config))
        assertTrue(NavigationBarConfig.loadConfigs(context).any { it.id == nav.id })
        assertTrue(ApplicationThemeManager.load().any { it.id == "removed" })
    }

    private fun saveApplications(configs: List<ApplicationThemeManager.Config>) {
        File(files, "applicationThemes.json").writeText(GSON.toJson(configs.map {
            it.copy(name = it.name.ifBlank { it.id })
        }))
    }

    private fun image(path: String): File = File(external, path).apply {
        parentFile!!.mkdirs()
        writeText("image")
    }

    private fun theme(name: String, path: String, night: Boolean = false) = ThemeConfig.Config(
        name, night, "#112233", "#223344", "#334455", "#445566", false, path, 0,
    )

    private fun navigation(id: String, icon: File) = NavigationBarConfig(
        id, id, false, icons = mapOf("homepage_normal" to icon.absolutePath),
    )

    private fun navDelete() = ApplicationThemeManager.DeleteOptions(deleteDayBottomBar = true)
}
