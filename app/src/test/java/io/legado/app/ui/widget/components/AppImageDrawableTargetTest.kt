package io.legado.app.ui.widget.components

import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import io.legado.app.ui.widget.components.image.AppImageRequestState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real CustomTarget/Painter wiring with mocked Android Drawables and real Compose snapshots.
 * Composition, Canvas drawing, RequestManager and platform decoding are outside this JVM boundary.
 */
class AppImageDrawableTargetTest {
    @Test
    fun `ready attaches resource starts animation and publishes resource dimensions`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(120, 80, animated = true)
        val states = mutableListOf<AppImageRequestState>()
        val dimensions = mutableListOf<Pair<Int, Int>>()
        val target = target(painter, states, dimensions)
        try {
            target.onResourceReady(resource, null)

            assertSame(resource, painter.resourceSlot.resource)
            assertNotNull(resource.callback)
            assertEquals(Size(120f, 80f), painter.intrinsicSize)
            assertEquals(listOf(AppImageRequestState.DISPLAYED), states)
            // The request is 96 x 72; publication must describe the delivered resource instead.
            assertEquals(listOf(120 to 80), dimensions)
            assertTrue((resource as Animatable).isRunning)
            verify(exactly = 1) { resource.setVisible(true, true) }
            verify(exactly = 1) { (resource as Animatable).start() }
        } finally {
            target.close()
        }
    }

    @Test
    fun `clear detaches before loading state and same target can deliver again`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(64, 32, animated = true)
        val placeholder = drawable(300, 200)
        val states = mutableListOf<AppImageRequestState>()
        val dimensions = mutableListOf<Pair<Int, Int>>()
        val target = AppImageDrawableTarget(
            painter, IntSize(96, 72),
            onStateChanged = { state ->
                if (state == AppImageRequestState.LOADING) assertDetached(painter, resource)
                states += state
            },
            onImageDimensions = { width, height -> dimensions += width to height },
        )
        try {
            target.onResourceReady(resource, null)
            val firstCallback = resource.callback

            target.onLoadCleared(placeholder)

            assertDetached(painter, resource)
            assertEquals(Size.Unspecified, painter.intrinsicSize)
            assertNull(placeholder.callback)
            assertEquals(listOf(64 to 32), dimensions)
            verify(exactly = 1) { resource.setVisible(false, false) }
            verify(exactly = 1) { (resource as Animatable).stop() }

            target.onResourceReady(resource, null)

            assertSame(resource, painter.resourceSlot.resource)
            assertNotNull(resource.callback)
            assertNotSame(firstCallback, resource.callback)
            assertTrue((resource as Animatable).isRunning)
            assertEquals(listOf(64 to 32, 64 to 32), dimensions)
            assertEquals(
                listOf(
                    AppImageRequestState.DISPLAYED,
                    AppImageRequestState.LOADING,
                    AppImageRequestState.DISPLAYED,
                ),
                states,
            )
        } finally {
            target.close()
        }
    }

    @Test
    fun `failure detaches before failed state and retry publishes only real dimensions`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(64, 32, animated = true)
        val error = drawable(400, 200)
        val states = mutableListOf<AppImageRequestState>()
        val dimensions = mutableListOf<Pair<Int, Int>>()
        val target = AppImageDrawableTarget(
            painter, IntSize(96, 72),
            onStateChanged = { state ->
                if (state == AppImageRequestState.FAILED) assertDetached(painter, resource)
                states += state
            },
            onImageDimensions = { width, height -> dimensions += width to height },
        )
        try {
            target.onResourceReady(resource, null)

            target.onLoadFailed(error)

            assertDetached(painter, resource)
            assertEquals(Size.Unspecified, painter.intrinsicSize)
            assertNull(error.callback)
            assertEquals(listOf(64 to 32), dimensions)
            verify(exactly = 1) { (resource as Animatable).stop() }

            val retry = drawable(90, 45)
            target.onResourceReady(retry, null)

            assertSame(retry, painter.resourceSlot.resource)
            assertEquals(Size(90f, 45f), painter.intrinsicSize)
            assertEquals(listOf(64 to 32, 90 to 45), dimensions)
            assertEquals(
                listOf(
                    AppImageRequestState.DISPLAYED,
                    AppImageRequestState.FAILED,
                    AppImageRequestState.DISPLAYED,
                ),
                states,
            )
        } finally {
            target.close()
        }
    }

    @Test
    fun `close detaches before external clear and repeated close does not release twice`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(64, 32, animated = true)
        val states = mutableListOf<AppImageRequestState>()
        val dimensions = mutableListOf<Pair<Int, Int>>()
        val target = target(painter, states, dimensions)
        target.onResourceReady(resource, null)

        target.close()

        // These assertions run before the callback RequestManager.clear may invoke reentrantly.
        assertDetached(painter, resource)
        assertEquals(Size.Unspecified, painter.intrinsicSize)
        target.onLoadCleared(null)
        target.onLoadFailed(null)
        target.close()

        assertDetached(painter, resource)
        assertEquals(listOf(AppImageRequestState.DISPLAYED), states)
        assertEquals(listOf(64 to 32), dimensions)
        verify(exactly = 1) { resource.setVisible(false, false) }
        verify(exactly = 1) { (resource as Animatable).stop() }
    }

    @Test
    fun `closed old target late callbacks cannot mutate new target resource`() = runTest {
        val painter = AppDrawablePainter()
        val oldResource = drawable(20, 10, animated = true)
        val oldStates = mutableListOf<AppImageRequestState>()
        val oldDimensions = mutableListOf<Pair<Int, Int>>()
        val old = target(painter, oldStates, oldDimensions)
        old.onResourceReady(oldResource, null)
        old.close()
        assertDetached(painter, oldResource)

        val newStates = mutableListOf<AppImageRequestState>()
        val newDimensions = mutableListOf<Pair<Int, Int>>()
        val newResource = drawable(50, 40, animated = true)
        val current = target(painter, newStates, newDimensions)
        val lateResource = drawable(300, 200, animated = true)
        try {
            current.onResourceReady(newResource, null)
            val attachedCallback = newResource.callback
            assertNotNull(attachedCallback)

            // A stale delivery may even contain the very Drawable now owned by the new target.
            old.onResourceReady(newResource, null)
            old.onResourceReady(lateResource, null)
            old.onLoadCleared(null)
            old.onLoadFailed(null)
            old.close()

            assertSame(newResource, painter.resourceSlot.resource)
            assertSame(attachedCallback, newResource.callback)
            assertEquals(Size(50f, 40f), painter.intrinsicSize)
            assertTrue((newResource as Animatable).isRunning)
            assertEquals(listOf(AppImageRequestState.DISPLAYED), newStates)
            assertEquals(listOf(50 to 40), newDimensions)
            assertEquals(listOf(AppImageRequestState.DISPLAYED), oldStates)
            assertEquals(listOf(20 to 10), oldDimensions)
            assertNull(lateResource.callback)
            assertFalse((lateResource as Animatable).isRunning)
            verify(exactly = 1) { (newResource as Animatable).start() }
            verify(exactly = 0) { (newResource as Animatable).stop() }
            verify(exactly = 0) { newResource.setVisible(false, false) }
            verify(exactly = 0) { (lateResource as Animatable).start() }
            verify(exactly = 0) { (lateResource as Animatable).stop() }
            verify(exactly = 0) { lateResource.setVisible(any(), any()) }
        } finally {
            current.close()
        }
    }

    @Test
    fun `host stop pauses animation without clearing and start resumes it`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(64, 32, animated = true)
        val target = target(painter, mutableListOf(), mutableListOf())
        try {
            target.onResourceReady(resource, null)
            assertTrue((resource as Animatable).isRunning)
            target.onStop()
            assertFalse(resource.isRunning)
            assertSame(resource, painter.resourceSlot.resource)
            assertNotNull(resource.callback)
            target.onStart()
            assertTrue(resource.isRunning)
            assertSame(resource, painter.resourceSlot.resource)
            target.onStop()
            val late = drawable(32, 16, animated = true)
            target.onResourceReady(late, null)
            assertFalse((late as Animatable).isRunning)
            target.onStart()
            assertTrue(late.isRunning)
        } finally {
            target.close()
        }
        target.onStart()
        assertFalse((resource as Animatable).isRunning)
        assertNull(painter.resourceSlot.resource)
    }

    @Test
    fun `nonpositive resource dimensions are neither published nor used for intrinsic size`() = runTest {
        val painter = AppDrawablePainter()
        val states = mutableListOf<AppImageRequestState>()
        val dimensions = mutableListOf<Pair<Int, Int>>()
        val target = target(painter, states, dimensions)
        try {
            listOf(0 to 80, 120 to 0, -1 to 80, 120 to -1).forEach { (width, height) ->
                val resource = drawable(width, height)
                target.onResourceReady(resource, null)
                assertSame(resource, painter.resourceSlot.resource)
                assertEquals(Size.Unspecified, painter.intrinsicSize)
                assertEquals(AppImageRequestState.DISPLAYED, states.last())
                assertTrue(dimensions.isEmpty())
            }
        } finally {
            target.close()
        }
    }

    @Test
    fun `animation writes snapshot state without invalidating intrinsic size observation`() = runTest {
        val painter = AppDrawablePainter()
        val resource = drawable(120, 80, animated = true)
        val target = target(painter, mutableListOf(), mutableListOf())
        target.onResourceReady(resource, null)
        // Flush attachment writes before observing, so they cannot masquerade as a frame change.
        Snapshot.sendApplyNotifications()
        val observer = SnapshotStateObserver { it() }
        var sizeInvalidations = 0
        val sizeScope = Any()
        val onSizeChanged: (Any) -> Unit = { sizeInvalidations++ }
        observer.start()
        try {
            observer.observeReads(sizeScope, onSizeChanged) {
                assertEquals(Size(120f, 80f), painter.intrinsicSize)
            }
            var frameStateWrites = 0
            val applyObserver = Snapshot.registerApplyObserver { changed, _ ->
                frameStateWrites += changed.size
            }
            try {
                Snapshot.withMutableSnapshot {
                    requireNotNull(resource.callback).invalidateDrawable(resource)
                }
                assertTrue("A real animation callback must still write redraw state", frameStateWrites > 0)
                assertEquals(0, sizeInvalidations)
            } finally {
                applyObserver.dispose()
            }

            target.onResourceReady(drawable(240, 160), null)
            Snapshot.sendApplyNotifications()
            assertEquals(1, sizeInvalidations)
            observer.observeReads(sizeScope, onSizeChanged) {
                assertEquals(Size(240f, 160f), painter.intrinsicSize)
            }

            target.onLoadCleared(null)
            Snapshot.sendApplyNotifications()
            assertEquals(2, sizeInvalidations)
            assertEquals(Size.Unspecified, painter.intrinsicSize)
        } finally {
            observer.stop()
            observer.clear()
            target.close()
        }
    }

    private fun target(
        painter: AppDrawablePainter,
        states: MutableList<AppImageRequestState>,
        dimensions: MutableList<Pair<Int, Int>>,
    ) = AppImageDrawableTarget(
        painter = painter,
        requestSize = IntSize(96, 72),
        onStateChanged = { states += it },
        onImageDimensions = { width, height -> dimensions += width to height },
    )

    private fun assertDetached(painter: AppDrawablePainter, resource: Drawable) {
        assertNull(painter.resourceSlot.resource)
        assertNull(painter.resourceSlot.drawable)
        assertNull(resource.callback)
        assertFalse((resource as Animatable).isRunning)
    }

    private fun drawable(width: Int, height: Int, animated: Boolean = false): Drawable {
        val interfaces = if (animated) arrayOf(Animatable::class) else emptyArray()
        val value = mockk<Drawable>(relaxed = true, moreInterfaces = interfaces)
        every { value.intrinsicWidth } returns width
        every { value.intrinsicHeight } returns height
        // MockK's relaxed setters do not retain Android Drawable's callback field.
        var callback: Drawable.Callback? = null
        every { value.callback } answers { callback }
        every { value.setCallback(any()) } answers { callback = firstArg() }
        if (animated) {
            val animation = value as Animatable
            var running = false
            every { animation.isRunning } answers { running }
            every { animation.start() } answers { running = true }
            every { animation.stop() } answers { running = false }
        }
        return value
    }
}
