package io.legado.app.data.repository.debug

import io.legado.app.model.debug.FlowLogItem
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Before
import org.junit.Test

class FlowLogRecorderTest {

    @Before
    fun setUp() {
        mockkObject(FlowLogRecorder)
        every { FlowLogRecorder.isEnabled } returns true
        FlowLogRecorder.clear()
    }

    @After
    fun tearDown() {
        every { FlowLogRecorder.isEnabled } returns true
        FlowLogRecorder.clear()
        unmockkAll()
    }

    @Test
    fun `clear rejects a queued record from the previous generation while enabled`() {
        val oldGeneration = generation()
        FlowLogRecorder.clear()

        enqueue(mockk<FlowLogItem>(relaxed = true), oldGeneration)

        assertTrue(FlowLogRecorder.isEnabled)
        assertTrue(FlowLogRecorder.getCurrentLogs().isEmpty())
    }

    @Test
    fun `disabled recorder rejects a queued record`() {
        val currentGeneration = generation()
        every { FlowLogRecorder.isEnabled } returns false

        enqueue(mockk<FlowLogItem>(relaxed = true), currentGeneration)

        assertTrue(FlowLogRecorder.getCurrentLogs().isEmpty())
    }

    @Test
    fun `old publisher cannot reserve the pending flag after clear`() {
        val oldGeneration = generation()
        FlowLogRecorder.clear()
        val method = FlowLogRecorder::class.java.getDeclaredMethod(
            "scheduleUpdate", java.lang.Long.TYPE
        )
        method.isAccessible = true

        method.invoke(FlowLogRecorder, oldGeneration)

        val field = FlowLogRecorder::class.java.getDeclaredField("pendingUpdate")
        field.isAccessible = true
        assertFalse((field.get(FlowLogRecorder) as AtomicBoolean).get())
    }

    private fun generation(): Long {
        val field = FlowLogRecorder::class.java.getDeclaredField("generation")
        field.isAccessible = true
        return field.getLong(FlowLogRecorder)
    }

    private fun enqueue(item: FlowLogItem, generation: Long) {
        val method = FlowLogRecorder::class.java.getDeclaredMethod(
            "addLog",
            FlowLogItem::class.java,
            java.lang.Long.TYPE
        )
        method.isAccessible = true
        method.invoke(FlowLogRecorder, item, generation)
    }
}
