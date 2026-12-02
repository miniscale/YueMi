package io.legado.app.ui.book.read.paragraphReview

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParagraphAudioStateTest {
    @Test fun `actual duration replaces missing metadata only for the active url`() {
        val initial = ParagraphAudioState(url = "audio", loading = true)
        assertEquals(0L, initial.displayDurationMs("audio", 0))
        val prepared = initial.withPlaybackSnapshot(
            playing = true,
            loading = false,
            positionMs = 2_500L,
            durationMs = 12_345L,
            seekable = true,
        )
        assertEquals(12_345L, prepared.displayDurationMs("audio", 0))
        assertEquals(4_000L, prepared.displayDurationMs("other", 4))
        assertEquals(0L, prepared.displayDurationMs("other", -1))
    }

    @Test fun `buffering and TIME_UNSET are represented without false playing state`() {
        val buffering = ParagraphAudioState(url = "audio").withPlaybackSnapshot(
            playing = true,
            loading = true,
            positionMs = 0L,
            durationMs = C.TIME_UNSET,
            seekable = true,
        )
        assertTrue(buffering.loading)
        assertFalse(buffering.playing)
        assertEquals(0L, buffering.durationMs)
        assertFalse(buffering.seekable)
        assertEquals("audio", buffering.url)
    }

    @Test fun `playback snapshot publishes position and seekability`() {
        val playing = ParagraphAudioState(url = "audio").withPlaybackSnapshot(
            playing = true,
            loading = false,
            positionMs = 3_500L,
            durationMs = 10_000L,
            seekable = true,
        )
        assertTrue(playing.playing)
        assertFalse(playing.loading)
        assertTrue(playing.seekable)
        assertEquals(3_500L, playing.positionMs)
        assertEquals(10_000L, playing.durationMs)
    }

    @Test fun `playback position is clamped to valid range`() {
        val negative = ParagraphAudioState().withPlaybackSnapshot(
            playing = false, loading = false, positionMs = -1L, durationMs = 10_000L, seekable = true,
        )
        val beyondDuration = ParagraphAudioState().withPlaybackSnapshot(
            playing = false, loading = false, positionMs = 20_000L, durationMs = 10_000L, seekable = true,
        )
        assertEquals(0L, negative.positionMs)
        assertEquals(10_000L, beyondDuration.positionMs)
    }
}
