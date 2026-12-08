package io.legado.app.ui.debuglog

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class DebugBallPositionTest {
    @Test
    fun `restores left half hidden position including minus one`() {
        assertEquals(Offset(-28f, 300f), DebugBallPosition.restore(-28, 300, Offset.Zero))
        assertEquals(Offset(-1f, 300f), DebugBallPosition.restore(-1, 300, Offset.Zero))
    }

    @Test
    fun `missing coordinate uses default`() {
        val default = Offset(100f, 200f)
        assertEquals(default, DebugBallPosition.restore(null, 30, default))
        assertEquals(default, DebugBallPosition.restore(30, null, default))
    }

    @Test
    fun `resize keeps half hidden edges reachable`() {
        val size = IntSize(400, 600)
        assertEquals(Offset(-28f, 544f), DebugBallPosition.constrain(Offset(-28f, 900f), size, 56f))
        assertEquals(Offset(372f, 400f), DebugBallPosition.constrain(Offset(900f, 400f), size, 56f))
        assertEquals(Offset(120f, 200f), DebugBallPosition.constrain(Offset(120f, 200f), size, 56f))
    }

    @Test
    fun `half hidden ball keeps full touch target inside window`() {
        val size = IntSize(400, 600)
        assertEquals(Offset(0f, 300f), DebugBallPosition.touchPosition(Offset(-28f, 300f), size, 56f))
        assertEquals(Offset(344f, 300f), DebugBallPosition.touchPosition(Offset(372f, 300f), size, 56f))
        assertEquals(Offset(120f, 200f), DebugBallPosition.touchPosition(Offset(120f, 200f), size, 56f))
        assertEquals(Offset.Zero, DebugBallPosition.touchPosition(Offset(-28f, 300f), IntSize(20, 20), 56f))
    }

    @Test
    fun `small window never throws or loses the whole ball`() {
        assertEquals(Offset(0f, 0f), DebugBallPosition.constrain(Offset(100f, -20f), IntSize(20, 20), 56f))
    }
}
