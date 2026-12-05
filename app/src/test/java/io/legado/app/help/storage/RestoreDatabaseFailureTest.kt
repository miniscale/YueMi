package io.legado.app.help.storage

import android.content.Context
import android.content.SharedPreferences
import splitties.init.appCtx
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.ServerDao
import io.legado.app.help.config.LocalConfig
import io.mockk.*
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** 调用生产数据库处理器，注入 DAO 故障；不将调度器模拟误作 Room 回滚测试。 */
class RestoreDatabaseFailureTest {
    private val dir = Files.createTempDirectory("restore-database-failure").toFile()
    private val database = mockk<AppDatabase>()
    private val servers = mockk<ServerDao>(relaxed = true)

    @Before fun setUp() {
        // LocalConfig 的对象初始化会立即捕获 SharedPreferences，必须先提供应用环境。
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        every { context.filesDir } returns dir
        every { context.getExternalFilesDir(any()) } returns dir
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns preferences
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        mockkObject(LocalConfig)
        every { appDb } returns database
        every { database.serverDao } returns servers
        every { LocalConfig.password } returns "test-password"
    }

    @After fun tearDown() {
        unmockkAll()
        dir.deleteRecursively()
    }

    @Test fun serverDaoExceptionReachesAggregateWithOriginalCause() = runTest {
        File(dir, "servers.json").writeText("[]")
        val error = IOException("server database write failed")
        every { servers.insert(*anyVararg()) } throws error
        val plan = RestorePlan.build(dir, setOf("servers.json"), RestorePolicy.Merge)
        val first = RestoreResult.run(listOf("config.xml", "servers.json")) { key ->
            if (key == "servers.json") invokeDatabase(plan)
        }
        assertEquals(RestoreStatus.Partial, first.status)
        assertSame(error, first.items.last().error)
        assertEquals(listOf("servers.json"), first.retryKeys)
        every { servers.insert(*anyVararg()) } just Runs
        val retried = RestoreResult.run(first.retryKeys, first) { invokeDatabase(plan) }
        assertEquals(RestoreStatus.Complete, retried.status)
        verify(exactly = 2) { servers.insert(*anyVararg()) }
        verify(exactly = 0) { servers.deleteAll() }
    }

    @Test fun wrongServerPasswordCannotDeleteOrInsertExistingRows() = runTest {
        File(dir, "servers.json").writeText(BackupAES("other-password").encryptBase64("[]"))
        val plan = RestorePlan.build(dir, setOf("servers.json"), RestorePolicy.Replace)
        val result = RestoreResult.run(listOf("servers.json")) { invokeDatabase(plan) }
        assertEquals(RestoreStatus.Failed, result.status)
        assertNotNull(result.items.single().error)
        verify(exactly = 0) { servers.deleteAll() }
        verify(exactly = 0) { servers.insert(*anyVararg()) }
    }

    private suspend fun invokeDatabase(plan: RestorePlan) {
        // 通过反射覆盖原私有处理器，避免为测试扩大恢复 API 或跳过生产解密/解析分支。
        val method = Restore::class.java.getDeclaredMethod(
            "restoreDatabase", RestorePlan::class.java, Function1::class.java, Continuation::class.java,
        ).apply { isAccessible = true }
        suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
            try {
                method.invoke(Restore, plan, null, continuation)
            } catch (error: InvocationTargetException) {
                throw requireNotNull(error.cause)
            }
        }
    }
}
