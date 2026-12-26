package io.legado.app.ui.widget.dialog

import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.BookSource
import io.legado.app.help.webView.WebJsExtensions
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class BottomWebViewConfigTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val source = BookSource()
    private val updates = Mutex()
    private val replies = mutableListOf<Pair<Boolean, Any>>()
    private lateinit var callback: WebJsExtensions.Callback

    @Before
    fun setUp() {
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
    }

    @After
    fun tearDown() = unmockkObject(AppLog)

    private fun CoroutineScope.requestConfig(
        json: String,
        apply: (BottomWebViewDialog.Config) -> Unit,
    ): Job {
        lateinit var job: Job
        callback = WebJsExtensions.Callback { config, reply ->
            job = launchBottomConfigUpdate(updates, config, reply, apply)
        }
        val bridge = WebJsExtensions(source, null, mockk(), callback = callback)
        bridge.requestFromBottomTemplate("upConfig", arrayOf(json)) { ok, data ->
            replies += ok to data
        }
        return job
    }

    @Test
    fun `配置在主线程应用完才成功应答一次`() = runTest(mainDispatcherRule.dispatcher) {
        val main = Thread.currentThread()
        var applied = false
        val request = requestConfig("""{"peekHeight":120}""") {
            assertEquals(main, Thread.currentThread())
            assertEquals(120, it.peekHeight)
            assertTrue(replies.isEmpty())
            applied = true
        }
        assertTrue(replies.isEmpty())
        request.join()
        assertTrue(applied)
        assertEquals(listOf(true to ""), replies)
    }

    @Test
    fun `解析失败不应用且只回一次失败`() = runTest(mainDispatcherRule.dispatcher) {
        requestConfig("{") { throw AssertionError("不应应用解析失败的配置") }.join()
        val (ok, data) = replies.single()
        assertEquals(false, ok)
        assertTrue(data.toString().isNotBlank())
    }

    @Test
    fun `应用异常不提前成功也不重复应答`() = runTest(mainDispatcherRule.dispatcher) {
        requestConfig("{}") { throw IllegalArgumentException("无效高度") }.join()
        assertEquals(listOf(false to "无效高度"), replies)
    }

    @Test
    fun `连续请求按发起顺序应用且失败不阻塞下一次`() = runTest(mainDispatcherRule.dispatcher) {
        val heights = mutableListOf<Int?>()
        val first = requestConfig("""{"peekHeight":1}""") {
            heights += it.peekHeight
            throw IllegalArgumentException("无效高度")
        }
        val second = requestConfig("""{"peekHeight":2}""") { heights += it.peekHeight }
        first.join()
        second.join()
        assertEquals(listOf(1, 2), heights)
        assertEquals(listOf(false to "无效高度", true to ""), replies)
    }

    @Test
    fun `投递成功消息本身失败时不再尝试第二次应答`() = runTest(mainDispatcherRule.dispatcher) {
        launchBottomConfigUpdate(updates, "{}", { ok, data ->
            replies += ok to data
            throw IllegalStateException("页面已离开")
        }) {}.join()
        assertEquals(listOf(true to ""), replies)
    }

    @Test
    fun `视图取消和应用抛出的取消均不应答或报错`() = runTest(mainDispatcherRule.dispatcher) {
        val viewScope = CoroutineScope(coroutineContext + Job())
        val request = viewScope.requestConfig("{}") { throw AssertionError("不可再操作视图") }
        viewScope.cancel()
        request.join()
        val closingScope = CoroutineScope(coroutineContext + Job())
        closingScope.requestConfig("{}") { closingScope.cancel() }.join()
        val cancelled = requestConfig("{}") { throw CancellationException() }
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertTrue(replies.isEmpty())
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `没有配置接收者时返回失败而非成功或挂起`() {
        val bridge = WebJsExtensions(source, null, mockk())
        bridge.requestFromBottomTemplate("upConfig", arrayOf("{}")) { ok, data ->
            replies += ok to data
        }
        assertEquals(false, replies.single().first)
    }
}
