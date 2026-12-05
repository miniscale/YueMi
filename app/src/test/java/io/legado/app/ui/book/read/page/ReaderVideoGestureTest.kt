package io.legado.app.ui.book.read.page

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReaderVideoGestureTest {
    private fun gesture(x: Float = 100f, seekable: Boolean = true, duration: Long = 100_000) =
        ReaderVideoGestureState(10f).apply { start(x, 200f, 1000f, 500f, 50_000, duration, seekable) }

    @Test fun thresholdAndDirectionStayLocked() {
        val state = gesture()
        state.move(105f, 205f)
        assertEquals(ReaderVideoGestureState.Mode.PENDING, state.mode)
        state.move(130f, 220f)
        assertEquals(ReaderVideoGestureState.Mode.SEEK, state.mode)
        state.move(140f, 450f)
        assertEquals(ReaderVideoGestureState.Mode.SEEK, state.mode)
        assertEquals(54_000L, state.finish())
        assertNull(state.finish())
    }

    @Test fun sidesAndBounds() {
        val left = gesture()
        left.move(101f, -800f)
        assertEquals(ReaderVideoGestureState.Mode.BRIGHTNESS, left.mode)
        assertEquals(1f, left.level(0.4f), 0f)
        val right = gesture(900f)
        right.move(901f, 900f)
        assertEquals(ReaderVideoGestureState.Mode.VOLUME, right.mode)
        assertEquals(0f, right.level(0.4f), 0f)
        assertNull(right.finish())
        val seek = gesture()
        seek.move(2000f, 200f)
        assertEquals(100_000L, seek.finish())
    }

    @Test fun cancellationAndInvalidDurationNeverSeek() {
        val cancelled = gesture()
        cancelled.move(500f, 200f)
        cancelled.cancel()
        cancelled.move(900f, 200f)
        assertNull(cancelled.finish())
        listOf(gesture(seekable = false), gesture(duration = -1), gesture(duration = 0)).forEach {
            it.move(500f, 200f)
            assertNull(it.finish())
        }
    }

    @Test fun brightnessCapturesReaderChangesBeforeNextGesture() {
        data class Target(var brightness: Float)
        val window = Target(-1f)
        val session = ReaderVideoGestureBrightness<Target>({ it.brightness }, { target, value -> target.brightness = value })
        session.bind(window)
        window.brightness = 0.4f
        session.set(0.7f)
        session.release()
        assertEquals(0.4f, window.brightness, 0f)
        session.bind(window)
        session.set(0.6f)
        window.brightness = 0.8f
        session.set(0.9f)
        session.release()
        assertEquals(0.8f, window.brightness, 0f)
    }

    @Test fun brightnessRestoresBothWindowsWithoutOverwritingNewReaderValue() {
        data class Target(var brightness: Float)
        val inline = Target(-1f)
        val full = Target(0.3f)
        val session = ReaderVideoGestureBrightness<Target>({ it.brightness }, { target, value -> target.brightness = value })
        session.bind(inline)
        session.set(0.7f)
        session.bind(full)
        assertEquals(-1f, inline.brightness, 0f)
        assertEquals(0.7f, full.brightness, 0f)
        session.bind(inline)
        assertEquals(0.3f, full.brightness, 0f)
        inline.brightness = 0.8f
        session.release()
        assertEquals(0.8f, inline.brightness, 0f)
        session.bind(full)
        assertEquals(0.3f, full.brightness, 0f)
    }
}
