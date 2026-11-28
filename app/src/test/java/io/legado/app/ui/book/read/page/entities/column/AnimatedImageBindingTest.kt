package io.legado.app.ui.book.read.page.entities.column

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnimatedImageBindingTest {

    @Test
    fun `visible image loads and attaches only once across repeated draws`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        val loaded = CompletableDeferred<Image?>()
        var loads = 0
        val loader: suspend () -> Image? = {
            loads++
            loaded.await()
        }

        repeat(3) { fixture.binding.attach(host, backgroundScope, loader) }
        runCurrent()
        assertEquals(1, loads)
        loaded.complete(image)
        runCurrent()
        repeat(3) { fixture.binding.attach(host, backgroundScope, loader) }

        assertSame(image, fixture.binding.resource)
        assertEquals(listOf(host), image.attachedHosts)
        assertEquals(listOf(host), fixture.readyHosts)
        assertEquals(0, image.releases)
        fixture.binding.detach(host)
    }

    @Test
    fun `detach cancels a pending load without waiting for its result`() = runTest {
        val fixture = Fixture()
        val host = Host()
        var cancelled = false
        fixture.binding.attach(host, backgroundScope) {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        runCurrent()

        fixture.binding.detach(host)
        runCurrent()

        assertTrue(cancelled)
        assertNull(fixture.binding.resource)
        assertTrue(fixture.readyHosts.isEmpty())
    }

    @Test
    fun `late result after detach is released without attaching or invalidating`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        val loaded = CompletableDeferred<Image?>()
        fixture.binding.attach(host, backgroundScope) {
            // A decoder may finish even after its coroutine was cancelled.
            withContext(NonCancellable) { loaded.await() }
        }
        runCurrent()
        fixture.binding.detach(host)
        loaded.complete(image)
        runCurrent()

        assertNull(fixture.binding.resource)
        assertTrue(image.attachedHosts.isEmpty())
        assertEquals(1, image.releases)
        assertTrue(fixture.readyHosts.isEmpty())
    }

    @Test
    fun `old completion cannot replace the image loaded after reentry`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val oldImage = Image()
        val currentImage = Image()
        val oldLoaded = CompletableDeferred<Image?>()
        fixture.binding.attach(host, backgroundScope) {
            withContext(NonCancellable) { oldLoaded.await() }
        }
        runCurrent()
        fixture.binding.detach(host)
        fixture.binding.attach(host, backgroundScope) { currentImage }
        runCurrent()
        oldLoaded.complete(oldImage)
        runCurrent()

        assertSame(currentImage, fixture.binding.resource)
        assertEquals(listOf(host), currentImage.attachedHosts)
        assertTrue(oldImage.attachedHosts.isEmpty())
        assertEquals(1, oldImage.releases)
        assertEquals(0, currentImage.releases)
        fixture.binding.detach(host)
    }

    @Test
    fun `detach stops and releases the current image exactly once`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        fixture.binding.attach(host, backgroundScope) { image }
        runCurrent()

        fixture.binding.detach(host)
        fixture.binding.detach(host)

        assertNull(fixture.binding.resource)
        assertEquals(1, image.stops)
        assertEquals(1, image.releases)
        assertEquals(listOf("stop", "release"), image.cleanupEvents)
    }

    @Test
    fun `reentry starts a new load after releasing the old image`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val first = Image()
        val second = Image()
        var loads = 0
        val loader: suspend () -> Image? = { if (++loads == 1) first else second }
        fixture.binding.attach(host, backgroundScope, loader)
        runCurrent()
        fixture.binding.detach(host)
        fixture.binding.attach(host, backgroundScope, loader)
        runCurrent()

        assertEquals(2, loads)
        assertEquals(1, first.releases)
        assertEquals(listOf(host), second.attachedHosts)
        assertSame(second, fixture.binding.resource)
        fixture.binding.detach(host)
    }

    @Test
    fun `an old host cannot detach an image rebound to another host`() = runTest {
        val fixture = Fixture()
        val firstHost = Host()
        val secondHost = Host()
        val image = Image()
        var loads = 0
        val loader: suspend () -> Image? = {
            loads++
            image
        }
        fixture.binding.attach(firstHost, backgroundScope, loader)
        runCurrent()
        fixture.binding.attach(secondHost, backgroundScope, loader)
        runCurrent()

        fixture.binding.detach(firstHost)

        assertEquals(1, loads)
        assertSame(image, fixture.binding.resource)
        assertEquals(listOf(firstHost, secondHost), image.attachedHosts)
        assertEquals(0, image.releases)
        fixture.binding.detach(secondHost)
        assertEquals(1, image.releases)
    }

    @Test
    fun `failed load can be retried on the next visible draw`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        fixture.binding.attach(host, backgroundScope) { null }
        runCurrent()
        fixture.binding.attach(host, backgroundScope) { image }
        runCurrent()

        assertSame(image, fixture.binding.resource)
        assertEquals(listOf(host), image.attachedHosts)
        fixture.binding.detach(host)
    }

    @Test
    fun `decoder exception leaves no resource and allows retry`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        fixture.binding.attach(host, backgroundScope) { error("decoder failed") }
        runCurrent()
        assertNull(fixture.binding.resource)
        assertTrue(fixture.readyHosts.isEmpty())

        fixture.binding.attach(host, backgroundScope) { image }
        runCurrent()

        assertSame(image, fixture.binding.resource)
        assertEquals(listOf(host), image.attachedHosts)
        fixture.binding.detach(host)
    }

    @Test
    fun `loader cancellation is preserved and does not block reentry`() = runTest {
        val fixture = Fixture()
        val host = Host()
        val image = Image()
        var loadJob: Job? = null
        fixture.binding.attach(host, backgroundScope) {
            loadJob = currentCoroutineContext()[Job]
            throw CancellationException("decoder cancelled")
        }
        runCurrent()
        assertTrue(loadJob!!.isCancelled)
        assertNull(fixture.binding.resource)

        fixture.binding.attach(host, backgroundScope) { image }
        runCurrent()

        assertSame(image, fixture.binding.resource)
        fixture.binding.detach(host)
    }

    private class Host

    private class Image {
        val attachedHosts = arrayListOf<Host>()
        var stops = 0
        var releases = 0
        val cleanupEvents = arrayListOf<String>()
    }

    private class Fixture {
        val readyHosts = arrayListOf<Host>()
        val binding = AnimatedImageBinding<Host, Image>(
            onAttach = { host, image -> image.attachedHosts.add(host) },
            onDetach = { image ->
                image.stops++
                image.cleanupEvents.add("stop")
            },
            onRelease = { image ->
                image.releases++
                image.cleanupEvents.add("release")
            },
            onReady = { host -> readyHosts.add(host) },
        )
    }
}
