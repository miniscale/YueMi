package io.legado.app.ui.debuglog.viewmodel

import io.legado.app.model.debug.DebugCategory
import io.legado.app.model.debug.DebugEvent
import io.legado.app.model.debug.DebugLevel
import io.legado.app.model.debug.FlowLogItem
import io.legado.app.model.debug.FlowStage
import io.legado.app.model.debug.SourceSubCategory
import io.legado.app.model.debug.SourceType
import org.junit.Assert.assertEquals
import org.junit.Test

class DebugLogFilterTest {
    private val event = DebugEvent(
        level = DebugLevel.INFO,
        category = DebugCategory.RULE,
        subCategory = SourceSubCategory.RULE,
        message = "message",
        detail = "DETAIL needle"
    )

    private val flow = FlowLogItem(
        requestId = "request", sourceUrl = null, sourceName = null,
        stage = FlowStage.PARSE, operation = null, message = "message",
        detail = "DETAIL needle"
    )

    @Test
    fun `source includes rule events and filters subclass and detail case insensitively`() {
        val events = listOf(event, event.copy(subCategory = SourceSubCategory.UPDATE))
        assertEquals(listOf(event), DebugLogFilter.events(
            events, DebugCategory.SOURCE, SourceSubCategory.RULE, "detail NEEDLE"
        ))
        assertEquals(emptyList<DebugEvent>(), DebugLogFilter.events(
            events, DebugCategory.RSS, null, null
        ))
    }

    @Test
    fun `category counts include rules in source and traverse logs once`() {
        val entries = listOf(
            event.copy(category = DebugCategory.APP),
            event.copy(category = DebugCategory.SOURCE),
            event,
            event,
            event.copy(category = DebugCategory.TOAST)
        )
        var accesses = 0
        val logs = object : AbstractList<DebugEvent>() {
            override val size: Int get() = entries.size
            override fun get(index: Int): DebugEvent {
                accesses++
                return entries[index]
            }
        }

        val counts = DebugLogFilter.categoryCounts(logs)

        assertEquals(entries.size, accesses)
        assertEquals(DebugCategory.entries.associateWith {
            when (it) {
                DebugCategory.ALL -> 5
                DebugCategory.APP, DebugCategory.TOAST -> 1
                DebugCategory.SOURCE -> 3
                DebugCategory.RULE -> 2
                else -> 0
            }
        }, counts)
        assertEquals(
            DebugCategory.entries.associateWith { 0 },
            DebugLogFilter.categoryCounts(emptyList())
        )
    }

    @Test
    fun `event search covers message detail url and source name`() {
        val events = listOf(
            event.copy(detail = null, message = "needle"), event,
            event.copy(detail = null, url = "https://needle"),
            event.copy(detail = null, sourceName = "needle source")
        )
        assertEquals(events, DebugLogFilter.events(events, DebugCategory.ALL, null, "NEEDLE"))
        assertEquals(events, DebugLogFilter.events(events, DebugCategory.ALL, null, "  "))
    }

    @Test
    fun `flow filters source type stage and all searchable fields`() {
        val bookFlows = listOf(
            flow, flow.copy(detail = null, rule = "needle"),
            flow.copy(detail = null, result = "needle"),
            flow.copy(detail = null, url = "https://needle"),
            flow.copy(detail = null, sourceName = "needle"),
            flow.copy(detail = null, message = "needle")
        )
        val rss = flow.copy(sourceType = SourceType.RSS)
        val network = flow.copy(stage = FlowStage.NETWORK)
        assertEquals(bookFlows, DebugLogFilter.flows(
            bookFlows + rss + network, DebugCategory.SOURCE, FlowStage.PARSE, "NEEDLE"
        ))
        assertEquals(listOf(rss), DebugLogFilter.flows(
            bookFlows + rss, DebugCategory.RSS, null, null
        ))
    }
}
