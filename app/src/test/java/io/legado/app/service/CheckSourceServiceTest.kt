package io.legado.app.service

import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CheckSourceServiceTest {
    @Test
    fun `notification offers only the next valid control and acknowledges transitions once`() = runTest {
        val control = CheckSourceControl()
        assertEquals(IntentAction.pause, control.nextAction)
        assertNull(control.applyAction(IntentAction.resume))
        assertEquals(EventBus.CHECK_SOURCE_PAUSED, control.applyAction(IntentAction.pause))
        assertEquals(IntentAction.resume, control.nextAction)
        assertNull(control.applyAction(IntentAction.pause))
        val waiting = async(start = CoroutineStart.UNDISPATCHED) { control.awaitIfPaused() }
        assertFalse(waiting.isCompleted)
        assertEquals(EventBus.CHECK_SOURCE_RESUMED, control.applyAction(IntentAction.resume))
        waiting.await()
        assertEquals(IntentAction.pause, control.nextAction)
        assertNull(control.applyAction(IntentAction.resume))
    }
}
