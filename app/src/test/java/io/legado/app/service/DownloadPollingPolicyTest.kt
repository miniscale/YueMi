package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadPollingPolicyTest {

    @Test
    fun `polling completes only when every active id was observed terminal`() {
        val activeIds = setOf(1L, 2L, 3L)
        val terminalIds = setOf(1L, 2L, 3L)

        assertTrue(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = activeIds,
                observedIds = activeIds,
                terminalIds = terminalIds
            )
        )
        assertFalse(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = activeIds,
                observedIds = setOf(1L, 2L),
                terminalIds = setOf(1L, 2L)
            )
        )
        assertFalse(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = activeIds,
                observedIds = activeIds,
                terminalIds = setOf(1L, 2L)
            )
        )
    }

    @Test
    fun `empty cursor does not imply polling completion`() {
        assertFalse(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = setOf(1L),
                observedIds = emptySet(),
                terminalIds = setOf(1L)
            )
        )
    }

    @Test
    fun `empty tracking set does not imply polling completion`() {
        assertFalse(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = emptySet(),
                observedIds = emptySet(),
                terminalIds = emptySet()
            )
        )
    }

    @Test
    fun `terminal history is excluded before querying remaining active ids`() {
        val activeIds = setOf(2L)
        val terminalHistory = setOf(1L)

        assertTrue(
            DownloadPollingPolicy.allTrackedDownloadsTerminal(
                activeIds = activeIds,
                observedIds = activeIds,
                terminalIds = activeIds + terminalHistory
            )
        )
    }

    @Test
    fun `持续缺失的旧任务退出轮询且不影响同时下载的新任务`() {
        val state = DownloadTaskState()
        state.addTask(1L, "old", "old.bin", 10)
        state.addTask(2L, "new", "new.bin", 11)
        val ids = setOf(1L, 2L)
        val running = mapOf(2L to DownloadSnapshot(DownloadStatus.RUNNING, 100L, 12L))

        for (now in listOf(0L, 500L, 1_000L, 1_500L)) {
            assertEquals(running, state.pollDownloads(ids, now) { running })
            assertEquals(DownloadStatus.PENDING, state.getTask(1L)?.status)
        }
        val resolved = state.pollDownloads(ids, 2_000L) { running }
        assertEquals(DownloadStatus.FAILED, resolved[1L]?.status)
        assertEquals(DownloadStatus.RUNNING, state.getTask(2L)?.status)
        assertFalse(DownloadPollingPolicy.allTrackedDownloadsTerminal(ids, resolved.keys, setOf(1L)))

        val remaining = setOf(2L)
        val completed = state.pollDownloads(remaining, 3_000L) {
            mapOf(2L to DownloadSnapshot(DownloadStatus.SUCCESSFUL, 100L, 100L))
        }
        assertTrue(DownloadPollingPolicy.allTrackedDownloadsTerminal(remaining, completed.keys, ids))
        assertEquals(DownloadStatus.SUCCESSFUL, state.getTask(2L)?.status)
    }

    @Test
    fun `查询失败和重新出现都中断连续缺失的判定`() {
        val errors = mutableListOf<Exception?>()
        val state = DownloadTaskState(onQueryFailure = { errors.add(it) })
        state.addTask(1L, "url", "file.bin", 10)
        val ids = setOf(1L)
        state.pollDownloads(ids, 0L) { emptyMap() }
        state.pollDownloads(ids, 1_000L) { emptyMap() }
        state.pollDownloads(ids, 2_000L) { throw IllegalStateException("游标读取失败") }
        state.pollDownloads(ids, 3_000L) { emptyMap() }
        state.pollDownloads(ids, 4_000L) { null }
        state.pollDownloads(ids, 5_000L) { emptyMap() }
        state.pollDownloads(ids, 6_000L) { emptyMap() }
        assertEquals(DownloadStatus.PENDING, state.getTask(1L)?.status)
        assertEquals(2, errors.size)

        state.pollDownloads(ids, 7_000L) {
            mapOf(1L to DownloadSnapshot(DownloadStatus.PAUSED, 100L, 12L))
        }
        state.pollDownloads(ids, 8_000L) { emptyMap() }
        state.pollDownloads(ids, 9_000L) { emptyMap() }
        assertEquals(DownloadStatus.PAUSED, state.getTask(1L)?.status)
        val resolved = state.pollDownloads(ids, 10_000L) { emptyMap() }
        assertEquals(DownloadStatus.FAILED, resolved[1L]?.status)
        assertTrue(DownloadPollingPolicy.allTrackedDownloadsTerminal(ids, resolved.keys, ids))
    }

    @Test
    fun `取消后同地址新任务不继承缺失次数且旧查询不能修改新任务`() {
        val removed = mutableListOf<Long>()
        val state = DownloadTaskState(
            readSystemStatus = { DownloadStatus.RUNNING },
            removeSystemDownload = { removed.add(it) }
        )
        state.addTask(1L, "url", "file.bin", 10)
        state.pollDownloads(setOf(1L), 0L) { emptyMap() }
        state.pollDownloads(setOf(1L), 1_000L) { emptyMap() }
        assertTrue(state.cancelDownload(1L))
        state.addTask(2L, "url", "file.bin", 11)
        state.pollDownloads(setOf(1L), 2_000L) {
            mapOf(2L to DownloadSnapshot(DownloadStatus.FAILED, 0L, 0L))
        }
        state.pollDownloads(setOf(2L), 3_000L) { emptyMap() }
        assertEquals(listOf(1L), removed)
        assertEquals(2L, state.getAllTasks().single().id)
        assertEquals(DownloadStatus.PENDING, state.getTask(2L)?.status)
    }
}
