package io.legado.app.lib.permission

import org.junit.Assert.*
import org.junit.Test

class PermissionRequestQueueTest {
    @Test fun slowRequestKeepsOwnershipAndFifoOrder() {
        val queue = PermissionRequestQueue<String>()
        queue.add("A", "first")
        queue.add("B", "second")
        queue.add("C", "third")
        assertEquals("first", queue.current("A"))
        assertNull(queue.current("B"))
        assertNull(queue.finish("stale"))
        assertEquals("first", queue.finish("A"))
        assertEquals("second", queue.current("B"))
        assertNull(queue.finish("A"))
        assertEquals("second", queue.finish("B"))
        assertEquals("third", queue.current("C"))
    }

    @Test fun cancellationAndRecreatedActivityResolveOnlyMatchingId() {
        val queue = PermissionRequestQueue<String>()
        queue.add("A", "first")
        queue.add("B", "second")
        assertEquals("first", queue.current("A"))
        assertEquals("first", queue.current("A"))
        assertEquals("first", queue.finish("A"))
        assertNull(queue.current("A"))
        assertNull(queue.finish("A"))
        assertEquals("second", queue.current("B"))
    }
}
