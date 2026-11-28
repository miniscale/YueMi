package io.legado.app.ui.debuglog

import androidx.compose.ui.platform.ComposeView
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.data.repository.debug.FlowLogRecorder
import io.legado.app.data.repository.debug.RssExecutionRecorder
import io.legado.app.model.debug.RssExecutionStep
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DebugFloatingBallManagerTest {
    @Before
    fun setUp() {
        mockkObject(DebugFloatingBallManager, FlowLogRecorder, DebugEventCenter, RssExecutionRecorder)
        every { DebugFloatingBallManager.hide() } just Runs
        every { FlowLogRecorder.clear() } just Runs
        every { DebugEventCenter.clearSync() } just Runs
        every { RssExecutionRecorder.isEnabled } returns true
        RssExecutionRecorder.clear()
    }

    @After
    fun tearDown() {
        RssExecutionRecorder.clear()
        unmockkAll()
    }

    @Test
    fun `stale callback cannot clear newer pending show ownership`() = withPendingShow { view ->
        val oldView = mockk<ComposeView>()
        listOf(1 to oldView, 1 to view, 2 to oldView).forEach { (token, callbackView) ->
            DebugFloatingBallManager.clearPendingShow(token, callbackView)
            assertEquals(true, field("isAttaching").get(DebugFloatingBallManager))
            assertSame(view, field("floatingBallView").get(DebugFloatingBallManager))
        }
    }

    @Test
    fun `matching callback clears its own pending show ownership`() = withPendingShow { view ->
        DebugFloatingBallManager.clearPendingShow(2, view)
        assertEquals(false, field("isAttaching").get(DebugFloatingBallManager))
        assertNull(field("floatingBallView").get(DebugFloatingBallManager))
    }

    private fun withPendingShow(block: (ComposeView) -> Unit) {
        val fields = listOf("showToken", "isAttaching", "floatingBallView").map(::field)
        val originals = fields.map { it.get(DebugFloatingBallManager) }
        val view = mockk<ComposeView>()
        try {
            fields[0].set(DebugFloatingBallManager, 2)
            fields[1].set(DebugFloatingBallManager, true)
            fields[2].set(DebugFloatingBallManager, view)
            block(view)
        } finally {
            fields.forEachIndexed { index, field ->
                field.set(DebugFloatingBallManager, originals[index])
            }
        }
    }

    private fun field(name: String) = DebugFloatingBallManager.javaClass.getDeclaredField(name).apply {
        isAccessible = true
    }

    @Test
    fun `disabling floating ball clears rss records and rule replay snapshots`() {
        val session = RssExecutionRecorder.startSession("https://source", "source")
        session.success(RssExecutionStep.PARSE_LIST)
        session.ruleSuccess(RssExecutionStep.PARSE_RULE_TITLE, output = "title")

        DebugFloatingBallManager.updateFloatingBallState(false)

        verify(exactly = 1) { DebugFloatingBallManager.hide() }
        verify(exactly = 1) { FlowLogRecorder.clear() }
        verify(exactly = 1) { DebugEventCenter.clearSync() }
        assertTrue(RssExecutionRecorder.getCurrentRecords().isEmpty())
        assertTrue(RssExecutionRecorder.getCurrentRuleRecords().isEmpty())
        assertTrue(RssExecutionRecorder.recordsFlow.replayCache.single().isEmpty())
        assertTrue(RssExecutionRecorder.ruleRecordsFlow.replayCache.single().isEmpty())
    }
}
