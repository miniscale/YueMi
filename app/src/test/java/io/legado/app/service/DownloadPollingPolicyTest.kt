package io.legado.app.service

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
}
