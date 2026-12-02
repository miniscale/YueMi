package io.legado.app.service

import androidx.media3.exoplayer.ExoPlayer
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.core.Observable
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.EventBus
import io.legado.app.constant.Status
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.BookDao
import io.legado.app.data.dao.BookChapterDao
import io.legado.app.data.entities.Book
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.model.AudioPlay
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.*
import android.content.Intent
import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.lifecycle.LifecycleRegistry
import androidx.media3.exoplayer.source.MediaSource
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.config.AppConfig
import splitties.init.appCtx

/**
 * Runs the real private pause body against a mocked ExoPlayer and real AudioPlay.saveRead.
 * A constructorless spy avoids creating a real Android service/context in JVM tests.
 * The completion assertion prevents swallowed fixture exceptions from looking like RED.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AudioPlayPauseRegressionTest {
    @get:Rule val main = MainDispatcherRule(StandardTestDispatcher())
    private lateinit var service: AudioPlayService
    private val player = mockk<ExoPlayer>(relaxed = true)
    private val dao = mockk<BookDao>()
    private val chapters = mockk<BookChapterDao>()
    private val database = mockk<AppDatabase>()
    private val events = mockk<Observable<Int>>(relaxed = true)
    private val writes = mutableListOf<Pair<String, Int>>()
    private var oldBook: Book? = null
    private var oldIndex = 0
    private var oldPosition = 0
    private var oldStatus = Status.STOP
    private var oldPause = true

    @Before fun setup() {
        oldBook = AudioPlay.book
        oldIndex = AudioPlay.durChapterIndex
        oldPosition = AudioPlay.durChapterPos
        oldStatus = AudioPlay.status
        oldPause = AudioPlayService.pause
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { database.bookDao } returns dao
        every { database.bookChapterDao } returns chapters
        every { chapters.getChapter(any<String>(), any<Int>()) } returns null
        every { dao.saveAudioProgress(any(), any(), any(), any(), any()) } answers {
            writes += arg<String>(0) to arg<Int>(2)
        }
        mockkObject(Coroutine.Companion)
        every { Coroutine.async<Unit>(any(), any(), any(), any(), any(), any()) } answers {
            Coroutine(scope = arg<CoroutineScope>(0), context = main.dispatcher,
                startOption = arg(2), executeContext = main.dispatcher,
                semaphore = arg(4), block = arg(5))
        }
        mockkObject(AudioPlay)
        every { AudioPlay.flushReadTime() } returns Unit
        mockkStatic(LiveEventBus::class)
        every { LiveEventBus.get<Int>(EventBus.AUDIO_STATE) } returns events
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val unsafe = unsafeClass.getDeclaredField("theUnsafe").apply {
            isAccessible = true
        }.get(null)
        val raw = unsafeClass.getMethod("allocateInstance", Class::class.java)
            .invoke(unsafe, AudioPlayService::class.java) as AudioPlayService
        service = spyk(raw, recordPrivateCalls = true)
        AudioPlayService::class.java.getDeclaredField("exoPlayer${'$'}delegate").apply {
            isAccessible = true
        }.set(service, lazyOf(player))
        // pause() calls this before its try block; do not touch uninitialized lazy lock fields.
        every { service["releaseWakeLocks"]() } returns Unit
        every { service["upMediaSessionPlaybackState"](any<Int>()) } returns Unit
        every { service["upAudioPlayNotification"]() } returns Unit
        every { player.currentPosition } returns 120480L
        every { player.playWhenReady } returns true
        AudioPlay.book = Book(bookUrl = "audio-test-A", durChapterIndex = 2, durChapterPos = 105000)
        AudioPlay.durChapterIndex = 2
        AudioPlay.durChapterPos = 120000
        val binding = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(binding)
        AudioPlayService::class.java.getDeclaredField("playerBinding").apply {
            isAccessible = true
        }.set(service, binding)
        AudioPlayService::class.java.getDeclaredField("mediaBound").apply {
            isAccessible = true
        }.setBoolean(service, true)
    }

    @After fun cleanup() {
        val binding = AudioPlayService::class.java.getDeclaredField("playerBinding").apply {
            isAccessible = true
        }.get(service) as? AudioPlay.PlaybackBinding
        binding?.let(AudioPlay::releasePlayer)
        AudioPlay.book = oldBook
        AudioPlay.durChapterIndex = oldIndex
        AudioPlay.durChapterPos = oldPosition
        AudioPlay.status = oldStatus
        AudioPlayService::class.java.getDeclaredField("pause").apply {
            isAccessible = true
        }.setBoolean(null, oldPause)
        unmockkObject(AudioPlay, Coroutine.Companion)
        unmockkStatic(LiveEventBus::class)
        unmockkStatic("io.legado.app.data.AppDatabaseKt")
    }

    @Test fun `pause persists exact player position even inside throttle interval`() = runTest(main.dispatcher) {
        // false avoids a real audio focus request; body remains the real private pause.
        AudioPlayService::class.java.getDeclaredMethod("pause", Boolean::class.javaPrimitiveType).apply {
            isAccessible = true
        }.invoke(service, false)
        advanceUntilIdle()
        verify(exactly = 1) { player.pause() }
        verify(exactly = 1) { service["upAudioPlayNotification"]() }
        // A completed pause plus missing DAO write is the desired semantic RED.
        assertEquals(listOf("audio-test-A" to 120480), writes)
        assertEquals(120480, AudioPlay.durChapterPos)
    }

    private fun invokePrivate(name: String, vararg arguments: Any): Any? {
        val types = arguments.map { if (it is Int) Int::class.javaPrimitiveType!! else it.javaClass }.toTypedArray()
        return AudioPlayService::class.java.getDeclaredMethod(name, *types).apply {
            isAccessible = true
        }.invoke(service, *arguments)
    }

    private fun setPause(value: Boolean) {
        AudioPlayService::class.java.getDeclaredField("pause").apply { isAccessible = true }
            .setBoolean(null, value)
    }

    @Test fun `accepted seek rebinds and restarts polling after old token became invalid`() = runTest(main.dispatcher) {
        setPause(false)
        every { service["upPlayProgress"]() } returns Unit
        every { player.isCurrentMediaItemSeekable } returns true
        every { player.currentPosition } returns 30000L
        AudioPlay.adjustProgress(30000)
        invokePrivate("adjustProgress", 30000)
        advanceUntilIdle()
        verify { player.seekTo(30000L) }
        verify(exactly = 1) { service["upPlayProgress"]() }
        assertEquals(30000, AudioPlay.durChapterPos)
        assertEquals("audio-test-A" to 30000, writes.last())
    }

    @Test fun `unseekable media restores real position and retains active polling token`() = runTest(main.dispatcher) {
        setPause(false)
        every { service["upPlayProgress"]() } returns Unit
        every { player.isCurrentMediaItemSeekable } returns false
        AudioPlay.adjustProgress(30000)
        invokePrivate("adjustProgress", 30000)
        advanceUntilIdle()
        verify(exactly = 0) { player.seekTo(any<Long>()) }
        verify(exactly = 1) { service["upPlayProgress"]() }
        assertEquals(120480, AudioPlay.durChapterPos)
        assertEquals("audio-test-A" to 120480, writes.last())
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    @Test fun `seek during queued prepare rebuilds media and discards prior prepare`() = runTest(main.dispatcher) {
        val oldChapter = AudioPlay.durChapter
        val oldUrl = AudioPlayService.url
        val registry = LifecycleRegistry.createUnsafe(service)
        val media = mockk<MediaSource>()
        // AppConfig eagerly reads appCtx preferences; provide only that JVM fixture boundary
        // before object mocking so Android's ActivityThread is never touched.
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        every { preferences.getLong(any(), any()) } answers { secondArg() }
        try {
            mockkObject(ExoPlayerHelper, AppConfig)
            every { service.lifecycle } returns registry
            every { service["requestFocus"]() } returns true
            every { service["acquireWakeLocks"]() } returns Unit
            every { AudioPlay.markReadStart() } returns Unit
            every { AppConfig.audioPlayCacheEnabled } returns false
            every { ExoPlayerHelper.getMediaSource(any(), any(), any(), any(), any()) } returns media
            AudioPlay.durChapter = null
            AudioPlayService::class.java.getDeclaredField("url").apply { isAccessible = true }.set(null, "[]")
            AudioPlayService::class.java.getDeclaredField("mediaBound").apply { isAccessible = true }.setBoolean(service, false)
            setPause(false)
            invokePrivate("play")
            // Before its lazy IO work runs, the user submits a seek in the same chapter.
            AudioPlay.adjustProgress(30000)
            invokePrivate("adjustProgress", 30000)
            advanceUntilIdle()
            verify(exactly = 1) { player.setMediaSource(media) }
            verify(exactly = 1) { player.prepare() }
            verify(exactly = 1) { player.seekTo(30000L) }
        } finally {
            AudioPlay.durChapter = oldChapter
            AudioPlayService::class.java.getDeclaredField("url").apply { isAccessible = true }.set(null, oldUrl)
            unmockkObject(ExoPlayerHelper, AppConfig)
            unmockkStatic(PreferenceManager::class)
            unmockkStatic("splitties.init.AppCtxKt")
        }
    }

    @Test fun `stop captures position before player resets`() = runTest(main.dispatcher) {
        var position = 120480L
        every { player.currentPosition } answers { position }
        every { player.stop() } answers { position = 0L }
        every { service["abandonFocus"]() } returns Unit
        invokePrivate("stopPlayback")
        advanceUntilIdle()
        assertEquals(listOf("audio-test-A" to 120480), writes)
        verifyOrder { service["savePlayerProgress"](); player.stop() }
    }

    @Test fun `destroy helper used by onDestroy captures before release`() = runTest(main.dispatcher) {
        var position = 120480L
        every { player.currentPosition } answers { position }
        every { player.release() } answers { position = 0L }
        invokePrivate("destroyPlayer")
        advanceUntilIdle()
        assertEquals(listOf("audio-test-A" to 120480), writes)
        verifyOrder { service["savePlayerProgress"](); player.release() }
    }

    @Test fun `late targeted stop cannot match replacement media in service`() = runTest(main.dispatcher) {
        val oldGeneration = AudioPlay.playbackBinding()!!.key.generation
        AudioPlay.book = Book(bookUrl = "replacement-B", durChapterIndex = 7)
        AudioPlay.durChapterIndex = 7
        val replacement = AudioPlay.playbackBinding()!!
        AudioPlay.bindPlayer(replacement)
        AudioPlayService::class.java.getDeclaredField("playerBinding").apply {
            isAccessible = true
        }.set(service, replacement)
        val intent = mockk<Intent>()
        every { intent.hasExtra("audioGeneration") } returns true
        every { intent.getLongExtra("audioGeneration", -1L) } returns oldGeneration
        val targets = AudioPlayService::class.java.getDeclaredMethod("targetsPlayer", Intent::class.java).apply {
            isAccessible = true
        }.invoke(service, intent) as Boolean
        assertFalse(targets)
        verify(exactly = 0) { player.stop() }
    }
}
