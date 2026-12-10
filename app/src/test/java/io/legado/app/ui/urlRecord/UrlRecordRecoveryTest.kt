package io.legado.app.ui.urlRecord

import app.cash.turbine.test
import io.legado.app.MainDispatcherRule
import io.legado.app.domain.gateway.UrlRecordGateway
import io.legado.app.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UrlRecordRecoveryTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())

    @Test fun `清理和统计失败可见_取消仍然透传`() = runTest {
        val fake = RecoveryGateway()
        val reported = mutableListOf<Throwable>()
        val vm = UrlRecordViewModel(fake, false, {}, { _, error -> reported.add(error) })
        val error = IllegalStateException("database unavailable")
        fake.mutationError = error
        assertEquals(0, vm.clearAll())
        assertEquals(0, vm.deleteOldRecords(7))
        assertEquals(0, vm.getOldRecordsCount(30))
        assertEquals(3, reported.size)
        vm.uiState.test { assertEquals("database unavailable", (awaitItem() as UrlRecordUIState.Error).message) }
        fake.mutationError = CancellationException("cancel")
        try { vm.clearAll(); fail("cancellation was swallowed") } catch (_: CancellationException) { }
        assertEquals(3, reported.size)
    }

    @Test fun `筛选流失败不被列表初始值遮蔽_重试重建四上游`() = runTest {
        val fake = RecoveryGateway()
        val vm = UrlRecordViewModel(fake, false, {}, { _, _ -> })
        vm.setVisible(true)
        runCurrent()
        vm.uiState.test { assertEquals("domain unavailable", (awaitItem() as UrlRecordUIState.Error).message) }
        fake.domainFailed = false
        vm.retry()
        runCurrent()
        assertEquals(4, fake.active)
        assertEquals(2, fake.domainStarts)
        vm.uiState.test { assertTrue(awaitItem() is UrlRecordUIState.Empty) }
        vm.setVisible(false)
        runCurrent()
        assertEquals(0, fake.active)
    }

    private class RecoveryGateway : UrlRecordGateway {
        var mutationError: Exception? = null
        var domainFailed = true
        var domainStarts = 0
        var active = 0
        private fun <T> tracked(value: T) = flow {
            active++
            try { emitAll(MutableStateFlow(value)) } finally { active-- }
        }
        override fun observePage(filter: UrlRecordFilter, before: UrlRecordCursor?) = tracked(UrlRecordPage(emptyList(), 0))
        override fun observeDomains(): Flow<List<String>> {
            domainStarts++
            return if (domainFailed) flow { throw IllegalStateException("domain unavailable") } else tracked(listOf("domain"))
        }
        override fun observeSourceNames() = tracked(listOf("source"))
        override fun observeMethods() = tracked(listOf("GET"))
        override suspend fun clearAll(): Int { mutationError?.let { throw it }; return 0 }
        override suspend fun deleteBefore(timestamp: Long) = clearAll()
        override suspend fun countBefore(timestamp: Long) = clearAll()
    }
}
