package io.legado.app.service

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadProgressTest {

    @Test
    fun `进度统计将等待下载中和暂停任务视为未完成`() {
        assertEquals(true, DownloadStatus.PENDING.isInProgress)
        assertEquals(true, DownloadStatus.RUNNING.isInProgress)
        assertEquals(true, DownloadStatus.PAUSED.isInProgress)
        assertEquals(false, DownloadStatus.SUCCESSFUL.isInProgress)
        assertEquals(false, DownloadStatus.FAILED.isInProgress)
    }

    @Test
    fun `calculates large download progress without integer multiplication overflow`() {
        assertEquals(30, DownloadProgress.calculate(30_000_000, 100_000_000))
    }

    @Test
    fun `calculates values on both sides of int multiplication overflow threshold`() {
        assertEquals(21, DownloadProgress.calculate(21_474_836, 100_000_000))
        assertEquals(21, DownloadProgress.calculate(21_474_837, 100_000_000))
    }

    @Test
    fun `handles largest int byte counts`() {
        assertEquals(100, DownloadProgress.calculate(Int.MAX_VALUE, Int.MAX_VALUE))
        assertEquals(49, DownloadProgress.calculate(Int.MAX_VALUE / 2, Int.MAX_VALUE))
    }

    @Test
    fun `unknown or zero size reports zero progress`() {
        assertEquals(0, DownloadProgress.calculate(0, 0))
        assertEquals(0, DownloadProgress.calculate(10, -1))
    }

    @Test
    fun `completed download reports full progress`() {
        assertEquals(100, DownloadProgress.calculate(100_000_000, 100_000_000))
    }

    @Test
    fun `calculates progress for byte counts larger than int`() {
        val threeGiB = 3L * 1024 * 1024 * 1024
        val fourGiB = 4L * 1024 * 1024 * 1024

        assertEquals(75, DownloadProgress.calculate(threeGiB, fourGiB))
    }

    @Test
    fun `clamps negative and over-complete long byte counts`() {
        assertEquals(0, DownloadProgress.calculate(-1L, 100L))
        assertEquals(100, DownloadProgress.calculate(101L, 100L))
        assertEquals(0, DownloadProgress.calculate(100L, 0L))
        assertEquals(0, DownloadProgress.calculate(100L, -1L))
    }

    @Test
    fun `calculates extreme long values without multiplication overflow`() {
        assertEquals(100, DownloadProgress.calculate(Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(99, DownloadProgress.calculate(Long.MAX_VALUE - 1, Long.MAX_VALUE))
    }

    @Test
    fun `download task retains byte counts larger than int`() {
        val threeGiB = 3L * 1024 * 1024 * 1024
        val task = DownloadTask(
            id = 1L,
            url = "https://example.com/file",
            fileName = "file.bin",
            notificationId = 1,
            startTime = 0L,
            totalSize = threeGiB,
            downloadedSize = threeGiB - 1
        )

        assertEquals(threeGiB, task.totalSize)
        assertEquals(threeGiB - 1, task.downloadedSize)
    }

    @Test
    fun `download state computes speed from long byte deltas`() {
        val state = DownloadTaskState()
        val id = 1_000_001L
        val threeGiB = 3L * 1024 * 1024 * 1024
        try {
            state.clear()
            state.addTask(id, "https://example.com/file", "file.bin", 1)
            state.updateTask(
                id,
                DownloadStatus.RUNNING,
                totalSize = 4L * 1024 * 1024 * 1024,
                downloadedSize = threeGiB
            )
            state.updateTask(
                id,
                DownloadStatus.RUNNING,
                totalSize = 4L * 1024 * 1024 * 1024,
                downloadedSize = threeGiB + 10L
            )

            val task = requireNotNull(state.getTask(id))
            assertEquals(threeGiB + 10L, task.downloadedSize)
            assertEquals(10L, task.speed)
        } finally {
            state.clear()
        }
    }

}
