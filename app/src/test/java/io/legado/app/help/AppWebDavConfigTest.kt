package io.legado.app.help

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.constant.PreferKey
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.webdav.Authorization
import io.legado.app.lib.webdav.ObjectNotFoundException
import io.legado.app.lib.webdav.WebDav
import io.legado.app.lib.webdav.WebDavException
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx

class AppWebDavConfigTest {
    private val context = mockk<Context>(relaxed = true)
    private val prefs = mockk<SharedPreferences>(relaxed = true)
    private var originalConfig: Any? = null

    private fun snapshot(): Any = AppWebDav::class.java.getDeclaredField("connectionConfig")
        .apply { isAccessible = true }.get(AppWebDav)

    private fun snapshotValue(snapshot: Any, name: String): Any? =
        snapshot.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(snapshot)

    @Before fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns prefs
        every { prefs.getString(any(), any()) } returns null
        mockkObject(AppConfig)
        every { AppConfig.webDavDir } returns null
        originalConfig = snapshot()
        every { prefs.getString(PreferKey.webDavAccount, any()) } returns "account"
        every { prefs.getString(PreferKey.webDavPassword, any()) } returns "password"
        mockkConstructor(WebDav::class)
        coEvery { anyConstructed<WebDav>().check() } returns true
        coEvery { anyConstructed<WebDav>().makeAsDir() } returns true
    }

    @After fun tearDown() {
        AppWebDav::class.java.getDeclaredField("connectionConfig").apply { isAccessible = true }
            .set(AppWebDav, originalConfig)
        unmockkAll()
    }

    @Test fun authorizedConfigurationPublishesOnlyAfterAllDirectoriesSucceed() = runTest {
        AppWebDav.upConfig()
        assertTrue(AppWebDav.isOk)
        val published = snapshot()
        assertEquals("account", snapshotValue(published, "authorization").let { it as Authorization }.username)
        assertNotNull(snapshotValue(published, "defaultBookWebDav"))
        assertEquals("https://dav.jianguoyun.com/dav/", snapshotValue(published, "root"))
        assertSame(published, snapshot())
        // 四个必需目录，加上 RemoteBookWebDav 构造时对 books 目录的既有初始化。
        coVerify(exactly = 5) { anyConstructed<WebDav>().makeAsDir() }
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun reconfigurationPublishesOneCompleteSnapshotAfterLastDirectory() = runTest {
        AppWebDav.upConfig()
        val previous = snapshot()
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns "https://new.example/dav/"
        every { prefs.getString(PreferKey.webDavAccount, any()) } returns "new-account"
        var directories = 0
        coEvery { anyConstructed<WebDav>().makeAsDir() } answers {
            assertSame(previous, snapshot())
            directories++
            true
        }
        AppWebDav.upConfig()
        // 最后一次是客户端构造器的 books 目录初始化，也必须发生在快照发布前。
        assertEquals(5, directories)
        val published = snapshot()
        assertNotSame(previous, published)
        assertEquals("https://new.example/dav/", snapshotValue(published, "root"))
        assertEquals("new-account", (snapshotValue(published, "authorization") as Authorization).username)
        assertNotSame(snapshotValue(previous, "defaultBookWebDav"), snapshotValue(published, "defaultBookWebDav"))
    }

    @Test fun freshDirectoryUsesTyped404ThenNormalizedBase() = runTest {
        assertDirectoryConfiguration(" https://example.com/dav ", " fresh ", "https://example.com/dav/", "fresh")
    }

    @Test fun defaultLegadoDirectoryUsesTyped404ThenDefaultBase() = runTest {
        assertDirectoryConfiguration("  ", "legado", "https://dav.jianguoyun.com/dav/", "legado")
    }

    @Test fun baseWithTrailingSlashDoesNotAddExtraSlash() = runTest {
        assertDirectoryConfiguration("https://example.com/dav/", "fresh", "https://example.com/dav/", "fresh")
    }

    private suspend fun assertDirectoryConfiguration(
        configuredBase: String,
        configuredDirectory: String,
        base: String,
        directory: String
    ) {
        val previous = snapshot()
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns configuredBase
        every { AppConfig.webDavDir } returns configuredDirectory
        // 按真实构造参数区分目录，避免只数调用次数而漏掉认证路径错误。
        unmockkConstructor(WebDav::class)
        mockkConstructor(WebDav::class)
        val auth = Authorization("account", "password")
        val root = "$base$directory/"
        val checks = mutableListOf<String>()
        val directories = mutableListOf<String>()
        coEvery { constructedWith<WebDav>(EqMatcher(base), EqMatcher(auth)).check() } answers {
            checks.add(base)
            true
        }
        listOf(root, "${root}bookProgress/", "${root}books/", "${root}background/").forEach { path ->
            coEvery { constructedWith<WebDav>(EqMatcher(path), EqMatcher(auth)).check() } answers {
                checks.add(path)
                throw ObjectNotFoundException("404 $path")
            }
            coEvery { constructedWith<WebDav>(EqMatcher(path), EqMatcher(auth)).makeAsDir() } answers {
                assertSame(previous, snapshot())
                directories.add(path)
                true
            }
        }
        AppWebDav.upConfig()
        assertEquals(listOf(root, base), checks)
        // 最后一次 books 初始化来自构造器；此时也不能提前发布。
        assertEquals(listOf(root, "${root}bookProgress/", "${root}books/", "${root}background/", "${root}books/"), directories)
        assertEquals(root, snapshotValue(snapshot(), "root"))
        assertEquals(auth, snapshotValue(snapshot(), "authorization"))
        assertNotNull(snapshotValue(snapshot(), "defaultBookWebDav"))
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun existingRootDoesNotRequireForbiddenParentPermission() = runTest {
        val base = "https://example.com/dav/"
        val root = "${base}legado/"
        val auth = Authorization("account", "password")
        val previous = snapshot()
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns base
        every { AppConfig.webDavDir } returns "legado"
        unmockkConstructor(WebDav::class)
        mockkConstructor(WebDav::class)
        val checks = mutableListOf<String>()
        val directories = mutableListOf<String>()
        coEvery { constructedWith<WebDav>(EqMatcher(root), EqMatcher(auth)).check() } answers {
            checks.add(root)
            true
        }
        coEvery { constructedWith<WebDav>(EqMatcher(base), EqMatcher(auth)).check() } answers {
            checks.add(base)
            throw WebDavException("403 parent")
        }
        listOf(root, "${root}bookProgress/", "${root}books/", "${root}background/").forEach { path ->
            coEvery { constructedWith<WebDav>(EqMatcher(path), EqMatcher(auth)).makeAsDir() } answers {
                assertSame(previous, snapshot())
                directories.add(path)
                true
            }
        }
        AppWebDav.upConfig()
        assertEquals(listOf(root), checks)
        assertEquals(listOf(root, "${root}bookProgress/", "${root}books/", "${root}background/", "${root}books/"), directories)
        assertEquals(root, snapshotValue(snapshot(), "root"))
        coVerify(exactly = 0) { constructedWith<WebDav>(EqMatcher(base), EqMatcher(auth)).check() }
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun baseAuthorizationFailuresKeepSnapshotAndPasswordBeforeCreatingDirectory() = runTest {
        val base = "https://example.com/dav/"
        val root = "${base}fresh/"
        val auth = Authorization("account", "password")
        val previous = snapshot()
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns " $base "
        every { AppConfig.webDavDir } returns "fresh"
        every { context.getString(any()) } returns "授权失败"
        val failures = listOf<Throwable?>(null, WebDavException("403"), WebDavException("500"), WebDavException("503"), java.io.IOException("offline"), CancellationException("cancel base"))
        failures.forEach { failure ->
            unmockkConstructor(WebDav::class)
            mockkConstructor(WebDav::class)
            val checks = mutableListOf<String>()
            coEvery { constructedWith<WebDav>(EqMatcher(root), EqMatcher(auth)).check() } answers {
                checks.add(root)
                throw ObjectNotFoundException("404 fresh")
            }
            coEvery { constructedWith<WebDav>(EqMatcher(base), EqMatcher(auth)).check() } answers {
                checks.add(base)
                if (failure != null) throw failure
                false
            }
            val error = runCatching { AppWebDav.upConfig() }.exceptionOrNull()
            assertEquals(listOf(root, base), checks)
            if (failure == null) assertTrue(error is WebDavException) else assertSame(failure, error)
            assertSame(previous, snapshot())
            coVerify(exactly = 0) { constructedWith<WebDav>(EqMatcher(root), EqMatcher(auth)).makeAsDir() }
            verify(exactly = 0) { prefs.edit() }
        }
    }

    @Test fun rootFailuresOtherThan404DoNotProbeBaseOrCreateDirectories() = runTest {
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns "https://example.com/dav/"
        every { AppConfig.webDavDir } returns "legado"
        every { context.getString(any()) } returns "授权失败"
        val previous = snapshot()
        val failures = listOf<Throwable?>(null, WebDavException("403"), WebDavException("500"), WebDavException("503"), java.io.IOException("offline"), CancellationException("cancel root"))
        failures.forEach { failure ->
            var probes = 0
            coEvery { anyConstructed<WebDav>().check() } answers {
                probes++
                if (failure != null) throw failure
                false
            }
            val error = runCatching { AppWebDav.upConfig() }.exceptionOrNull()
            assertEquals(1, probes)
            if (failure == null) assertTrue(error is WebDavException) else assertSame(failure, error)
            assertSame(previous, snapshot())
            verify(exactly = 0) { prefs.edit() }
        }
        coVerify(exactly = 0) { anyConstructed<WebDav>().makeAsDir() }
    }

    @Test fun missingRootEqualToBasePropagates404WithoutRechecking() = runTest {
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns "https://example.com/dav/"
        every { AppConfig.webDavDir } returns "  "
        val previous = snapshot()
        val error = ObjectNotFoundException("404 endpoint")
        var probes = 0
        coEvery { anyConstructed<WebDav>().check() } answers {
            probes++
            throw error
        }
        assertSame(error, runCatching { AppWebDav.upConfig() }.exceptionOrNull())
        assertEquals(1, probes)
        assertSame(previous, snapshot())
        coVerify(exactly = 0) { anyConstructed<WebDav>().makeAsDir() }
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun cancellationDuringClientConstructionDoesNotPublish() = runTest {
        val previous = snapshot()
        var directories = 0
        lateinit var outerJob: Job
        coEvery { anyConstructed<WebDav>().makeAsDir() } answers {
            assertSame(previous, snapshot())
            if (++directories == 5) outerJob.cancel()
            // 独立 runBlocking 正常返回 true，但调用 upConfig 的外层任务已被取消。
            true
        }
        val update = launch {
            outerJob = coroutineContext[Job]!!
            AppWebDav.upConfig()
        }
        update.join()
        assertEquals(5, directories)
        assertTrue(update.isCancelled)
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun failedReconfigurationRetainsOldRootAuthorizationAndClient() = runTest {
        AppWebDav.upConfig()
        val previous = snapshot()
        every { prefs.getString(PreferKey.webDavUrl, any()) } returns "https://new.example/dav/"
        every { prefs.getString(PreferKey.webDavAccount, any()) } returns "new-account"
        coEvery { anyConstructed<WebDav>().makeAsDir() } returnsMany listOf(true, true, true, false)
        assertTrue(runCatching { AppWebDav.upConfig() }.exceptionOrNull() is WebDavException)
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun unauthorizedConfigurationKeepsPasswordAndDoesNotPublish() = runTest {
        every { context.getString(any()) } returns "授权失败"
        coEvery { anyConstructed<WebDav>().check() } returns false
        val previous = snapshot()
        assertTrue(runCatching { AppWebDav.upConfig() }.exceptionOrNull() is WebDavException)
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
        coVerify(exactly = 0) { anyConstructed<WebDav>().makeAsDir() }
    }

    @Test fun directoryFailureDoesNotPublishOrEraseCredentials() = runTest {
        val previous = snapshot()
        coEvery { anyConstructed<WebDav>().makeAsDir() } returnsMany listOf(true, true, true, false)
        val failure = runCatching { AppWebDav.upConfig() }.exceptionOrNull()
        assertTrue(failure is WebDavException)
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun serviceAndNetworkFailuresAreNotAuthorizationFailure() = runTest {
        listOf(WebDavException("503"), java.io.IOException("offline")).forEach { error ->
            coEvery { anyConstructed<WebDav>().check() } throws error
            assertSame(error, runCatching { AppWebDav.upConfig() }.exceptionOrNull())
        }
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun directoryCancellationPreservesPreviousConfiguration() = runTest {
        val previous = snapshot()
        val error = CancellationException("cancel directory")
        coEvery { anyConstructed<WebDav>().makeAsDir() } throws error
        assertSame(error, runCatching { AppWebDav.upConfig() }.exceptionOrNull())
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
    }

    @Test fun cancellationPropagatesWithoutPublishingOrErasingCredentials() = runTest {
        val previous = snapshot()
        val cancellation = CancellationException("cancel check")
        coEvery { anyConstructed<WebDav>().check() } throws cancellation
        assertSame(cancellation, runCatching { AppWebDav.upConfig() }.exceptionOrNull())
        assertSame(previous, snapshot())
        verify(exactly = 0) { prefs.edit() }
    }
}
