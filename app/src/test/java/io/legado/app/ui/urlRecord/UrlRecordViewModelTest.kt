package io.legado.app.ui.urlRecord

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.UrlRecordGateway
import io.legado.app.domain.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UrlRecordViewModelTest {
    @get:Rule val main = MainDispatcherRule(kotlinx.coroutines.test.StandardTestDispatcher())

    @Test fun `不可见停止四个上游_恢复读取最新`() = runTest {
        val fake = FakeRecords()
        val vm = UrlRecordViewModel(fake, false, {}, { _, _ -> })
        assertEquals(0, fake.active)
        vm.setVisible(true)
        runCurrent()
        assertEquals(4, fake.active)
        vm.setVisible(false)
        runCurrent()
        assertEquals(0, fake.active)
        fake.page.value = UrlRecordPage(listOf(entry(101)), 101)
        vm.setVisible(true)
        runCurrent()
        vm.uiState.test {
            assertEquals(101L, (awaitItem() as UrlRecordUIState.Success).records.first().id)
        }
        vm.setVisible(false)
        runCurrent()
        assertEquals(0, fake.active)
    }

    @Test fun `翻页使用最后复合游标_筛选和清空重置第一页`() = runTest {
        val fake = FakeRecords()
        val vm = UrlRecordViewModel(fake, false, {}, { _, _ -> })
        vm.setVisible(true)
        runCurrent()
        vm.nextPage()
        runCurrent()
        assertEquals(UrlRecordCursor(1000, 1), fake.before)
        vm.filterByMethod("POST")
        runCurrent()
        assertNull(fake.before)
        assertEquals("POST", fake.filter.method)
        vm.clearAll()
        runCurrent()
        vm.uiState.test { assertTrue(awaitItem() is UrlRecordUIState.Empty) }
        vm.setVisible(false)
        runCurrent()
    }

    // Fake只提供状态和订阅计数，不重实现分页SQL；SQL由独立SQLite探针校验。
    private class FakeRecords : UrlRecordGateway {
        var active = 0
        var before: UrlRecordCursor? = null
        var filter = UrlRecordFilter()
        val page = MutableStateFlow(UrlRecordPage((100L downTo 1).map(::entry), 1000))
        private fun <T> tracked(upstream: Flow<T>) = flow {
            active++
            try { emitAll(upstream) } finally { active-- }
        }
        override fun observePage(filter: UrlRecordFilter, before: UrlRecordCursor?): Flow<UrlRecordPage> {
            this.filter = filter
            this.before = before
            return tracked(page)
        }
        override fun observeDomains() = tracked(MutableStateFlow(listOf("example")))
        override fun observeSourceNames() = tracked(MutableStateFlow(listOf("source")))
        override fun observeMethods() = tracked(MutableStateFlow(listOf("GET")))
        override suspend fun clearAll(): Int { page.value = UrlRecordPage(emptyList(), 0); return 100 }
        override suspend fun deleteBefore(timestamp: Long) = clearAll()
        override suspend fun countBefore(timestamp: Long) = 0
    }

    companion object {
        private fun entry(id: Long) = UrlRecordEntry(id, "url", "example", "GET", "source", null, 1000, 200, 1, null, null)
    }
}
