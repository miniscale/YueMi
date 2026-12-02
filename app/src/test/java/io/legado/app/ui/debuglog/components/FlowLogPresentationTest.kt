package io.legado.app.ui.debuglog.components

import io.legado.app.model.debug.FlowLogItem
import io.legado.app.model.debug.FlowStage
import org.junit.Assert.assertEquals
import org.junit.Test

class FlowLogPresentationTest {
    @Test
    fun `duration spans earliest start even when newest log is first`() {
        val logs = listOf(log(2000, 100), log(1000, 100))
        assertEquals(1100L, flowLogDuration(logs))
        assertEquals(1100L, flowLogDuration(logs.reversed()))
        assertEquals(0L, flowLogDuration(emptyList()))
    }

    @Test
    fun `pagination makes every log accessible with at most fifty composed rows`() {
        val logs = (0 until 123).map { log(it.toLong(), null) }
        val pages = (0..2).map { flowLogPage(logs, it) }
        assertEquals(listOf(50, 50, 23), pages.map { it.size })
        assertEquals(logs, pages.flatten())
        assertEquals(pages.last(), flowLogPage(logs, 50))
        assertEquals(pages.first(), flowLogPage(logs, -1))
        assertEquals(emptyList<FlowLogItem>(), flowLogPage(emptyList(), 2))
    }

    private fun log(start: Long, duration: Long?) = FlowLogItem(
        requestId = "request",
        sourceUrl = null,
        sourceName = null,
        stage = FlowStage.NETWORK,
        operation = null,
        message = "log",
        startTime = start,
        duration = duration
    )
}
