package io.legado.app.ui.main.explore.compose

import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.help.source.obtainExploreInfoMap
import io.legado.app.utils.InfoMap
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** 隔离持久化与脚本实现，验证筛选状态写入和动作结束后的刷新契约。 */
class ExploreKindsControllerTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val database = mockk<AppDatabase>()
    private val sources = mockk<BookSourceDao>()
    private val source = mockk<BookSource>()
    private val stored = mutableMapOf<String, MutableMap<String, String>>()
    private val infoMaps = mutableMapOf<String, InfoMap>()

    @Before
    fun setUp() {
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        mockkStatic("io.legado.app.help.source.ExploreInfoMapCacheKt")
        mockkObject(AppLog)
        every { appDb } returns database
        every { database.bookSourceDao } returns sources
        every { sources.getBookSource(any()) } returns source
        every { obtainExploreInfoMap(any()) } answers { infoMapFor(firstArg()) }
        every { AppLog.put(any(), any(), any(), any(), any()) } just Runs
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun initialReadsDoNotChangeVersionsOrDispatchAnAction() = runTest(mainDispatcherRule.dispatcher) {
        val controller = ExploreKindsController(null, this)
        assertEquals(0, controller.infoMapVersion("source-a"))
        assertSame(controller.infoMap("source-a"), controller.infoMap("source-a"))
        assertEquals(0, controller.infoMapVersion("source-a"))
        assertEquals(0, controller.refreshTick("source-a"))
        verify(exactly = 0) { source.evalJS(any(), any()) }
        verify(exactly = 0) { sources.getBookSource(any()) }
    }

    @Test
    fun writingThroughControllerUpdatesSharedMapAndNotifiesEveryWrite() = runTest(mainDispatcherRule.dispatcher) {
        val controller = ExploreKindsController(null, this)
        val sharedMap = controller.infoMap("source-a")

        controller.setInfoMapValue("source-a", "status", "finished")
        assertEquals("finished", sharedMap["status"])
        assertEquals(1, controller.infoMapVersion("source-a"))

        controller.setInfoMapValue("source-a", "status", "all")
        assertEquals("all", sharedMap["status"])
        assertEquals(2, controller.infoMapVersion("source-a"))
        // 只写入/回读状态不能隐式触发用户动作或重建整份发现分类。
        assertEquals(0, controller.refreshTick("source-a"))
        verify(exactly = 0) { source.evalJS(any(), any()) }
    }

    @Test
    fun versionsAndValuesAreIsolatedBySource() = runTest(mainDispatcherRule.dispatcher) {
        val controller = ExploreKindsController(null, this)
        controller.setInfoMapValue("source-a", "status", "finished")
        assertEquals(0, controller.infoMapVersion("source-b"))

        controller.setInfoMapValue("source-b", "status", "ongoing")
        controller.setInfoMapValue("source-a", "rating", "high")

        assertEquals(2, controller.infoMapVersion("source-a"))
        assertEquals(1, controller.infoMapVersion("source-b"))
        assertEquals("finished", controller.infoMap("source-a")["status"])
        assertEquals("ongoing", controller.infoMap("source-b")["status"])
        assertEquals(null, controller.infoMap("source-b")["rating"])
    }

    @Test
    fun successfulActionPublishesScriptMutationWithoutRefreshingOtherSources() = runTest(mainDispatcherRule.dispatcher) {
        val actionScope = CoroutineScope(Job())
        val controller = ExploreKindsController(null, actionScope)
        controller.setInfoMapValue("source-a", "status", "finished")
        every { source.evalJS("reset", any()) } answers {
            controller.infoMap("source-a")["status"] = "all"
            null
        }

        try {
            controller.evalAction("source-a", "reset", "clear filters")
            awaitActions(actionScope)
        } finally {
            actionScope.coroutineContext[Job]!!.cancel()
        }

        assertEquals("all", controller.infoMap("source-a")["status"])
        assertEquals(2, controller.infoMapVersion("source-a"))
        assertEquals(0, controller.infoMapVersion("source-b"))
        assertEquals(0, controller.refreshTick("source-a"))
        verify(exactly = 1) { source.evalJS("reset", any()) }
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun failedActionStillPublishesPartialMutationAndLogsFailure() = runTest(mainDispatcherRule.dispatcher) {
        val actionScope = CoroutineScope(Job())
        val controller = ExploreKindsController(null, actionScope)
        controller.setInfoMapValue("source-a", "status", "finished")
        val failure = IllegalStateException("failure after reset")
        var loggedFailure: Throwable? = null
        every { AppLog.put(any(), any(), any(), any(), any()) } answers {
            loggedFailure = secondArg()
            Unit
        }
        every { source.evalJS("reset then fail", any()) } answers {
            controller.infoMap("source-a")["status"] = "all"
            throw failure
        }

        try {
            controller.evalAction("source-a", "reset then fail", "clear filters")
            awaitActions(actionScope)
        } finally {
            actionScope.coroutineContext[Job]!!.cancel()
        }

        assertEquals("all", controller.infoMap("source-a")["status"])
        assertEquals(2, controller.infoMapVersion("source-a"))
        assertEquals(0, controller.infoMapVersion("source-b"))
        verify(exactly = 1) {
            AppLog.put("ExploreUI Button clear filters JavaScript error", any(), any(), any(), any())
        }
        // 跨调度器传播可能恢复异常栈；验证因果链保留原始异常，而非要求外层引用不变。
        assertSame(failure, generateSequence(loggedFailure) { it.cause }.lastOrNull())
    }

    private fun infoMapFor(sourceUrl: String): InfoMap = infoMaps.getOrPut(sourceUrl) {
        val values = stored.getOrPut(sourceUrl) { mutableMapOf() }
        mockk<InfoMap>().also { infoMap ->
            every { infoMap[any()] } answers { values[firstArg<String>()] }
            every { infoMap.put(any(), any()) } answers {
                values.put(firstArg(), secondArg())
            }
        }
    }

    // 控制器显式使用真实 IO 调度器；等待其结构化子任务结束，不用虚拟时间假装 IO 已完成。
    private suspend fun awaitActions(scope: CoroutineScope) {
        scope.coroutineContext[Job]!!.children.toList().joinAll()
    }
}
