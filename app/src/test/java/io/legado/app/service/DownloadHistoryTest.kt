package io.legado.app.service

import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadHistoryTest {
    private class History {
        var json = "[]"
        var writes = 0

        val removedDownloads = mutableListOf<Long>()
        var systemStatus: DownloadStatus? = null

        fun state() = DownloadTaskState(
            readHistory = { GSON.fromJsonArray<DownloadTask>(json).getOrThrow() },
            saveHistory = {
                json = GSON.toJson(it)
                writes++
            },
            readSystemStatus = { systemStatus },
            removeSystemDownload = { removedDownloads.add(it) }
        )
    }

    @Test
    fun `completed downloads survive state recreation with metadata`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/book", "book.epub", 10,
            sourceUrl = "https://example.com/page", downloadUrl = "https://example.com/book")
        state.updateTask(1L, DownloadStatus.SUCCESSFUL, 100, 300L, 300L)

        val restored = history.state()
        assertEquals(state.getTask(1L), restored.getTask(1L))
        assertEquals(DownloadStatus.SUCCESSFUL, restored.tasks.value.single().status)
    }

    @Test
    fun `enqueued tasks are saved before first progress update`() {
        val history = History()
        history.state().addTask(2L, "https://example.com/file", "file.bin", 11)
        assertEquals(DownloadStatus.PENDING, history.state().getTask(2L)?.status)
    }

    @Test
    fun `removing history and clearing all remain removed after recreation`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        state.addTask(2L, "https://example.com/2", "2.bin", 11)
        state.removeTask(1L)
        assertEquals(listOf(2L), history.state().getAllTasks().map { it.id })
        state.clear()
        assertTrue(history.state().getAllTasks().isEmpty())
    }

    @Test
    fun `removing completed history does not delete the file before service observes completion`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        state.updateTask(1L, DownloadStatus.SUCCESSFUL, 100, 100L, 100L)

        assertTrue(state.cancelDownload(1L))
        assertTrue(history.removedDownloads.isEmpty())
        assertTrue(history.state().getAllTasks().isEmpty())
    }

    @Test
    fun `dismissing stale progress notification retains history completed outside the process`() {
        for (terminalStatus in listOf(DownloadStatus.SUCCESSFUL, DownloadStatus.FAILED)) {
            val history = History()
            history.state().addTask(1L, "https://example.com/1", "1.bin", 10)
            history.systemStatus = terminalStatus
            val restored = history.state()

            assertFalse(restored.cancelDownload(1L, onlyIfActive = true))
            assertTrue(history.removedDownloads.isEmpty())
            assertEquals(1L, history.state().getAllTasks().single().id)
        }
    }

    @Test
    fun `deleting stale running record preserves file already completed by system`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        history.systemStatus = DownloadStatus.SUCCESSFUL

        assertTrue(state.cancelDownload(1L))
        assertTrue(history.removedDownloads.isEmpty())
        assertTrue(history.state().getAllTasks().isEmpty())
    }

    @Test
    fun `dismissing active download still cancels it and removes history`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        history.systemStatus = DownloadStatus.RUNNING

        assertTrue(state.cancelDownload(1L, onlyIfActive = true))
        assertEquals(listOf(1L), history.removedDownloads)
        assertTrue(history.state().getAllTasks().isEmpty())
    }

    @Test
    fun `batch history removal saves once and survives recreation`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        state.addTask(2L, "https://example.com/2", "2.bin", 11)
        state.addTask(3L, "https://example.com/3", "3.bin", 12)
        val writes = history.writes

        state.removeTasks(listOf(1L, 2L))

        assertEquals(writes + 1, history.writes)
        assertEquals(listOf(3L), history.state().getAllTasks().map { it.id })
        assertTrue(history.removedDownloads.isEmpty())
    }

    @Test
    fun `progress polling does not rewrite unchanged history on every tick`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "https://example.com/1", "1.bin", 10)
        state.updateTask(1L, DownloadStatus.RUNNING, 10, 100L, 10L)
        val writes = history.writes
        state.updateTask(1L, DownloadStatus.RUNNING, 20, 100L, 20L)
        assertEquals(writes, history.writes)
        state.updateTask(1L, DownloadStatus.SUCCESSFUL, 100, 100L, 100L)
        assertEquals(100L, history.state().getTask(1L)?.downloadedSize)
        assertEquals(0L, history.state().getTask(1L)?.speed)
    }

    @Test
    fun `系统移除记录后仅未完成项转为可重试失败并保留进度与来源`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "url", "file.bin", 10, sourceUrl = "page", downloadUrl = "url")
        state.updateTask(1L, DownloadStatus.RUNNING, 22, 100L, 22L)
        state.addTask(2L, "done", "done.bin", 11)
        state.updateTask(2L, DownloadStatus.SUCCESSFUL, 100, 100L, 100L)
        val expected = state.getTask(1L)!!.copy(status = DownloadStatus.FAILED, speed = 0L)
        val writes = history.writes

        repeat(4) { state.pollDownloads(setOf(1L, 2L), it * 1_000L) { emptyMap() } }

        assertEquals(writes + 1, history.writes)
        assertEquals(expected, history.state().getTask(1L))
        assertEquals(DownloadStatus.SUCCESSFUL, history.state().getTask(2L)?.status)
        assertFalse(state.cancelDownload(1L, onlyIfActive = true))
        assertTrue(history.removedDownloads.isEmpty())
    }

    @Test
    fun `missing rows inferred failed still checks system before retry deletes`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "url", "file.bin", 10)
        state.updateTask(1L, DownloadStatus.RUNNING, 50, 100L, 50L)
        repeat(3) { index ->
            state.pollDownloads(setOf(1L), index * 1_000L) { emptyMap() }
        }
        assertEquals(DownloadStatus.FAILED, state.getTask(1L)?.status)

        history.systemStatus = DownloadStatus.SUCCESSFUL
        state.cancelDownload(1L)

        assertTrue(history.removedDownloads.isEmpty())
        assertTrue(history.state().getAllTasks().isEmpty())
    }

    @Test
    fun `failed status query during retry does not remove system download`() {
        val history = History()
        val state = history.state()
        state.addTask(1L, "url", "file.bin", 10)
        state.updateTask(1L, DownloadStatus.FAILED)

        state.cancelDownload(1L)

        assertTrue(history.removedDownloads.isEmpty())
        assertTrue(history.state().getAllTasks().isEmpty())
    }
}
