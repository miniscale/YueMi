package io.legado.app.ui.widget.components.image

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ParagraphImageLifetimeTest {
    @Test fun `release is idempotent and prevents late initialization`() {
        val lifetime = AppImageLifetime()
        assertTrue(lifetime.isReady { true })
        var closes = 0
        lifetime.release { closes++ }
        lifetime.release { closes++ }
        assertEquals(1, closes)
        assertFalse(lifetime.isReady { fail("Released decoder queried"); true })
        assertThrows(IllegalStateException::class.java) {
            lifetime.use { fail("Late decoder init") }
        }
    }

    @Test fun `release waits until an active decoder operation exits`() {
        val lifetime = AppImageLifetime()
        val active = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val operations = AtomicInteger()
        val completedAtClose = AtomicInteger(-1)
        val worker = Thread {
            lifetime.use {
                active.countDown()
                check(finish.await(5, TimeUnit.SECONDS))
                operations.incrementAndGet()
            }
        }
        worker.start()
        assertTrue(active.await(5, TimeUnit.SECONDS))
        val closer = Thread {
            closing.countDown()
            lifetime.release {
                completedAtClose.set(operations.get())
                closed.countDown()
            }
        }
        closer.start()
        try {
            assertTrue(closing.await(5, TimeUnit.SECONDS))
            assertFalse(closed.await(100, TimeUnit.MILLISECONDS))
        } finally {
            finish.countDown()
        }
        assertTrue(closed.await(5, TimeUnit.SECONDS))
        worker.join(5000)
        closer.join(5000)
        assertEquals(1, completedAtClose.get())
        assertFalse(lifetime.isReady { true })
    }
}
