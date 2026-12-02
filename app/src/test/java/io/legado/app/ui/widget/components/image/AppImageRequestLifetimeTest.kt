package io.legado.app.ui.widget.components.image

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises the callback bridge used by the real Glide target and the slot used by its painter.
 * The standalone JVM runner cannot exercise Android Drawable, Compose snapshots/drawing or Glide.
 */
class AppImageRequestLifetimeTest {
    @Test
    fun `target clear detaches painter resource before placeholder state and callback returns`() = runTest {
        val events = mutableListOf<String>()
        val drawable = FakeDrawable()
        lateinit var slot: AppImageDrawableSlot<FakeDrawable>
        slot = drawableSlot(onDetach = {
            assertNull(slot.drawable)
            events += "detach"
        })
        val target = AppImageTargetCallbacks(slot, onStateChanged = { state ->
            if (state == AppImageRequestState.LOADING) {
                assertNull(slot.drawable)
                assertNull(drawable.callback)
                assertFalse(drawable.animating)
                events += "placeholder"
            }
        }, onResourceDisplayed = { it.animating = true })
        target.onResourceReady(drawable)
        assertSame(drawable, slot.drawable)
        assertTrue(drawable.animating)
        assertTrue(drawable.callback != null)

        assertTrue(target.onLoadCleared())
        events += "returned"

        assertNull(slot.drawable)
        assertNull(drawable.callback)
        assertFalse(drawable.animating)
        assertEquals(listOf("detach", "placeholder", "returned"), events)
    }

    @Test
    fun `same target can deliver again after clear`() = runTest {
        val drawable = FakeDrawable()
        val slot = drawableSlot()
        val states = mutableListOf<AppImageRequestState>()
        var displayed = 0
        val target = AppImageTargetCallbacks(slot, states::add) {
            it.animating = true
            displayed++
        }

        assertTrue(target.onResourceReady(drawable))
        assertTrue(target.onLoadCleared())
        assertNull(slot.drawable)
        assertTrue(target.onResourceReady(drawable))

        assertSame(drawable, slot.drawable)
        assertTrue(drawable.callback != null)
        assertTrue(drawable.animating)
        assertEquals(2, displayed)
        assertEquals(
            listOf(AppImageRequestState.DISPLAYED, AppImageRequestState.LOADING, AppImageRequestState.DISPLAYED),
            states,
        )
    }

    @Test
    fun `dispose detaches before external clear and rejects late callbacks`() = runTest {
        val drawable = FakeDrawable()
        val slot = drawableSlot()
        val states = mutableListOf<AppImageRequestState>()
        var displayed = 0
        val target = AppImageTargetCallbacks(slot, states::add) {
            it.animating = true
            displayed++
        }
        target.onResourceReady(drawable)

        target.close()
        // This is what RequestManager.clear(target) sees before its reentrant onLoadCleared.
        assertNull(slot.drawable)
        assertNull(drawable.callback)
        assertFalse(drawable.animating)
        assertFalse(target.onLoadCleared())
        val late = FakeDrawable()
        assertFalse(target.onResourceReady(late))
        assertFalse(target.onLoadFailed())
        target.close()

        assertNull(late.callback)
        assertFalse(late.animating)
        assertEquals(1, displayed)
        assertEquals(listOf(AppImageRequestState.DISPLAYED), states)
    }

    @Test
    fun `closed target cannot clear or replace a newer resource in shared painter slot`() = runTest {
        val slot = drawableSlot()
        val oldStates = mutableListOf<AppImageRequestState>()
        var oldDisplayed = 0
        val old = AppImageTargetCallbacks(slot, oldStates::add) { oldDisplayed++ }
        old.onResourceReady(FakeDrawable())
        old.close()
        val current = AppImageTargetCallbacks(slot, {}) { it.animating = true }
        val currentDrawable = FakeDrawable()
        current.onResourceReady(currentDrawable)
        val currentCallback = currentDrawable.callback

        assertFalse(old.onResourceReady(currentDrawable))
        assertFalse(old.onResourceReady(FakeDrawable()))
        assertFalse(old.onLoadCleared())
        assertFalse(old.onLoadFailed())
        old.close()

        assertSame(currentDrawable, slot.drawable)
        assertSame(currentCallback, currentDrawable.callback)
        assertTrue(currentDrawable.animating)
        assertEquals(1, oldDisplayed)
        assertEquals(listOf(AppImageRequestState.DISPLAYED), oldStates)
    }

    @Test
    fun `failure detaches before error state and target can retry`() = runTest {
        val slot = drawableSlot()
        val drawable = FakeDrawable()
        val states = mutableListOf<AppImageRequestState>()
        val target = AppImageTargetCallbacks(slot, onStateChanged = { state ->
            if (state == AppImageRequestState.FAILED) {
                assertNull(slot.drawable)
                assertNull(drawable.callback)
                assertFalse(drawable.animating)
            }
            states += state
        }, onResourceDisplayed = { it.animating = true })
        target.onResourceReady(drawable)

        assertTrue(target.onLoadFailed())
        assertTrue(target.onResourceReady(drawable))

        assertSame(drawable, slot.drawable)
        assertTrue(drawable.animating)
        assertEquals(
            listOf(AppImageRequestState.DISPLAYED, AppImageRequestState.FAILED, AppImageRequestState.DISPLAYED),
            states,
        )
    }

    @Test
    fun `frame invalidation does not invalidate intrinsic size dependency`() = runTest {
        var frameInvalidations = 0
        var resourceChanges = 0
        val slot = drawableSlot(
            onFrameInvalidated = { frameInvalidations++ },
            onResourceChanged = { resourceChanges++ },
        )
        val drawable = FakeDrawable()
        slot.show(drawable)
        val afterAttach = resourceChanges

        drawable.callback?.invoke()

        assertEquals(1, frameInvalidations)
        assertEquals(afterAttach, resourceChanges)
        slot.show(null)
        assertEquals(afterAttach + 1, resourceChanges)
    }

    @Test
    fun `stale invalidation after detach cannot invalidate new drawable`() = runTest {
        val first = FakeDrawable()
        val second = FakeDrawable()
        var frames = 0
        val slot = drawableSlot(onFrameInvalidated = { frames++ })
        slot.show(first)
        val staleCallback = first.callback
        slot.show(second)
        staleCallback?.invoke()
        second.callback?.invoke()

        assertEquals(1, frames)
        assertNull(first.callback)
        assertSame(second, slot.drawable)
    }

    @Test
    fun `clear detaches before attaching fallback and rejects callbacks from cleared resource`() = runTest {
        val events = mutableListOf<String>()
        var frames = 0
        lateinit var slot: AppImageDrawableSlot<FakeDrawable>
        slot = AppImageDrawableSlot(
            attach = { drawable, invalidate ->
                events += "attach:${drawable.name}"
                drawable.callback = invalidate
                val detach: () -> Unit = {
                    assertNull(slot.resource)
                    events += "detach:${drawable.name}"
                    drawable.callback = null
                    drawable.animating = false
                }
                detach
            },
            detachUnattached = {},
            onFrameInvalidated = { frames++ },
            onResourceChanged = {},
        )
        val resource = FakeDrawable("resource")
        val fallback = FakeDrawable("fallback")
        slot.show(resource)
        slot.setFallback(fallback)
        val staleCallback = resource.callback

        slot.clearResource()
        staleCallback?.invoke()
        fallback.callback?.invoke()

        assertSame(fallback, slot.drawable)
        assertNull(resource.callback)
        assertEquals(1, frames)
        assertEquals(listOf("attach:resource", "detach:resource", "attach:fallback"), events)
    }

    @Test
    fun `superseded target cannot mutate current request even when drawable is reused`() = runTest {
        for (reuseDrawable in listOf(false, true)) {
            for (operation in listOf("clear", "fail", "close", "ready")) {
                val slot = drawableSlot()
                val oldStates = mutableListOf<AppImageRequestState>()
                var displayed = 0
                val old = AppImageTargetCallbacks(slot, oldStates::add) { displayed++ }
                val first = FakeDrawable()
                old.onResourceReady(first)
                val current = AppImageTargetCallbacks(slot, {}) { it.animating = true }
                val next = if (reuseDrawable) first else FakeDrawable()
                current.onResourceReady(next)
                val callback = next.callback
                when (operation) {
                    "clear" -> assertFalse(old.onLoadCleared())
                    "fail" -> assertFalse(old.onLoadFailed())
                    "close" -> old.close()
                    "ready" -> assertFalse(old.onResourceReady(FakeDrawable()))
                }
                assertSame(next, slot.drawable)
                assertSame(callback, next.callback)
                assertTrue(next.animating)
                assertEquals(1, displayed)
                assertEquals(listOf(AppImageRequestState.DISPLAYED), oldStates)
                current.close()
                assertNull(slot.drawable)
            }
        }
    }

    private fun drawableSlot(
        onDetach: () -> Unit = {},
        onFrameInvalidated: () -> Unit = {},
        onResourceChanged: () -> Unit = {},
    ) = AppImageDrawableSlot<FakeDrawable>(
        attach = { drawable, invalidate ->
            drawable.callback = invalidate
            val detach: () -> Unit = {
                onDetach()
                drawable.callback = null
                drawable.animating = false
            }
            detach
        },
        detachUnattached = { it.callback = null; it.animating = false },
        onFrameInvalidated = onFrameInvalidated,
        onResourceChanged = onResourceChanged,
    )

    private class FakeDrawable(val name: String = "drawable") {
        var callback: (() -> Unit)? = null
        var animating = false
    }
}
