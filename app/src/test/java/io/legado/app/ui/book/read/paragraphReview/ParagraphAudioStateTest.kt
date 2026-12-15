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
        assertTrue(buffering.playWhenReady)
        assertFalse(buffering.ended)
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
            playWhenReady = true,
        )
        assertTrue(playing.playing)
        assertTrue(playing.playWhenReady)
        assertFalse(playing.ended)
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
        assertFalse(negative.playWhenReady)
    }

    @Test fun `position-only snapshots keep playback bar projection equal`() {
        val first = ParagraphAudioState(url = "audio", positionMs = 1_000L, durationMs = 8_000L,
            playing = true, playWhenReady = true)
        val next = first.copy(positionMs = 1_250L)

        assertEquals(first.playbackBarProjection(), next.playbackBarProjection())
    }

    @Test fun `audio row projection is active only for its own url or failure`() {
        val active = ParagraphAudioState(url = "active", positionMs = 2_000L, playing = true)
        val failed = ParagraphAudioState(failedUrl = "failed")

        assertEquals(active, active.forAudioUrl("active"))
        assertEquals(ParagraphAudioState(), active.forAudioUrl("other"))
        assertEquals(failed, failed.forAudioUrl("failed"))
        assertEquals(ParagraphAudioState(), failed.forAudioUrl("other"))
    }

    @Test fun `paused while buffering keeps loading but exposes resume action and semantics`() {
        val pausedBuffering = ParagraphAudioState(url = "audio").withPlaybackSnapshot(
            playing = false,
            loading = true,
            positionMs = 0L,
            durationMs = C.TIME_UNSET,
            seekable = false,
            playWhenReady = false,
        )
        assertFalse(pausedBuffering.playing)
        assertTrue(pausedBuffering.loading)
        assertFalse(pausedBuffering.playWhenReady)
        assertEquals(ParagraphAudioToggleAction.RESUME, paragraphAudioToggleAction(pausedBuffering))

        val buffering = pausedBuffering.withPlaybackSnapshot(
            playing = false,
            loading = true,
            positionMs = 0L,
            durationMs = C.TIME_UNSET,
            seekable = false,
            playWhenReady = true,
        )
        assertEquals(ParagraphAudioToggleAction.PAUSE, paragraphAudioToggleAction(buffering))
        assertEquals(
            ParagraphAudioToggleAction.PAUSE,
            paragraphAudioToggleAction(ParagraphAudioState(url = "audio", loading = true, playWhenReady = true)),
        )
        assertEquals(ParagraphAudioToggleAction.RESUME, paragraphAudioToggleAction(ParagraphAudioState()))
    }

    @Test fun `ended playback with retained playWhenReady exposes resume and restart clears end state`() {
        val ended = ParagraphAudioState(url = "audio").withPlaybackSnapshot(
            playing = false,
            loading = false,
            positionMs = 10_000L,
            durationMs = 10_000L,
            seekable = true,
            playWhenReady = true,
            ended = true,
        )
        assertFalse(ended.playing)
        assertTrue(ended.playWhenReady)
        assertTrue(ended.ended)
        assertEquals(ParagraphAudioToggleAction.RESUME, paragraphAudioToggleAction(ended))

        // 手动重播从 ENDED 切回播放期望后，主按钮恢复暂停语义；连续续播下一项也使用该新状态。
        val restarted = ended.withPlaybackSnapshot(
            playing = false,
            loading = true,
            positionMs = 0L,
            durationMs = 10_000L,
            seekable = true,
            playWhenReady = true,
            ended = false,
        )
        assertTrue(restarted.playWhenReady)
        assertFalse(restarted.ended)
        assertEquals(ParagraphAudioToggleAction.PAUSE, paragraphAudioToggleAction(restarted))

        val endedAgain = ended.withPlaybackSnapshot(
            playing = false,
            loading = false,
            positionMs = 10_000L,
            durationMs = 10_000L,
            seekable = true,
            playWhenReady = false,
            ended = true,
        )
        assertEquals(ParagraphAudioToggleAction.RESUME, paragraphAudioToggleAction(endedAgain))
    }
}
