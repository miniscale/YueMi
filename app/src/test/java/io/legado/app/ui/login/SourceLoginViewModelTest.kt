package io.legado.app.ui.login

import android.app.Application
import android.content.Intent
import androidx.lifecycle.viewModelScope
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.AppLog
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.BookSource
import io.legado.app.utils.toastOnUi
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class SourceLoginViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(StandardTestDispatcher())

    private val application = mockk<Application>()
    private val dao = mockk<BookSourceDao>()
    private val intent = mockk<Intent>()
    private lateinit var viewModel: SourceLoginViewModel

    @Before
    fun setUp() {
        mockkStatic("io.legado.app.data.AppDatabaseKt", "io.legado.app.utils.ToastUtilsKt")
        mockkObject(AppLog)
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
        every { application.toastOnUi(any<CharSequence>(), any<Int>()) } returns Unit
        val db = mockk<AppDatabase>()
        every { appDb } returns db
        every { db.bookSourceDao } returns dao
        every { intent.getIntExtra("bookType", 0) } returns 0
        every { intent.getStringExtra("key") } returns "source"
        every { intent.getStringExtra("type") } returns "bookSource"
        every { intent.getStringExtra("bookUrl") } returns null
        viewModel = spyk(SourceLoginViewModel(application))
        every { viewModel.context } returns application
    }

    @After
    fun tearDown() {
        unmockkObject(AppLog)
        unmockkStatic("io.legado.app.data.AppDatabaseKt", "io.legado.app.utils.ToastUtilsKt")
    }

    @Test
    fun `书源已删除时保留提示并通知页面关闭一次`() = runTest(mainDispatcherRule.dispatcher) {
        every { dao.getBookSource("source") } returns null
        val events = mutableListOf<String>()
        viewModel.initData(intent, { events += "success" }, { events += "error" })
        viewModel.viewModelScope.coroutineContext.job.children.single().join()

        assertEquals(listOf("error"), events)
        verify(exactly = 1) { application.toastOnUi("未找到书源", any<Int>()) }
        verify(exactly = 0) { AppLog.put(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `有效书源仍携带登录头和表单数据进入成功分支`() = runTest(mainDispatcherRule.dispatcher) {
        val source = mockk<BookSource>()
        every { dao.getBookSource("source") } returns source
        every { source.getHeaderMap(true) } returns hashMapOf("key" to "value")
        every { source.getLoginInfoMap() } returns mutableMapOf("field" to "text")
        val events = mutableListOf<String>()
        viewModel.initData(intent, {
            assertSame(source, it)
            events += "success"
        }, { events += "error" })
        viewModel.viewModelScope.coroutineContext.job.children.single().join()

        assertEquals(listOf("success"), events)
        assertEquals(mapOf("key" to "value"), viewModel.headerMap)
        assertEquals(mapOf("field" to "text"), viewModel.loginInfo)
        verify(exactly = 0) { application.toastOnUi(any<CharSequence>(), any<Int>()) }
    }
}
