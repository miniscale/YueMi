package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException

private const val MILLIS_PER_SECOND = 1_000L

@Immutable
internal data class ParagraphAudioState(
    val url: String? = null,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val failedUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val seekable: Boolean = false,
)

/** Prepared duration wins over optional server metadata only for the matching audio. */
internal fun ParagraphAudioState.displayDurationMs(url: String, metadataSeconds: Int): Long =
    if (this.url == url && durationMs > 0L) durationMs
    else metadataSeconds.coerceAtLeast(0).toLong() * MILLIS_PER_SECOND

/** Normalize Media3's unknown duration and clamp progress before publishing it to the UI. */
internal fun ParagraphAudioState.withPlaybackSnapshot(
    playing: Boolean,
    loading: Boolean,
    positionMs: Long,
    durationMs: Long,
    seekable: Boolean,
): ParagraphAudioState {
    val validDuration = durationMs.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
    val validPosition = positionMs.coerceAtLeast(0L)
    return copy(
        playing = playing && !loading,
        loading = loading,
        positionMs = if (validDuration > 0L) validPosition.coerceAtMost(validDuration) else validPosition,
        durationMs = validDuration,
        seekable = seekable && validDuration > 0L,
    )
}

/** 单页面只允许一个短配音实例；宿主 STOPPED 和离开 composition 时均释放。 */
@OptIn(UnstableApi::class)
internal class ParagraphAudioPlayer(
    context: Context,
    private val logError: (String, Throwable) -> Unit,
) {
    private val appContext = context.applicationContext
    private val playerHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private val positionUpdater = object : Runnable {
        override fun run() {
            val current = player ?: return
            if (!current.isPlaying) return
            publishState(current)
            playerHandler.postDelayed(this, POSITION_UPDATE_INTERVAL_MS)
        }
    }

    var state by mutableStateOf(ParagraphAudioState())
        private set

    fun toggle(url: String) {
        try {
            val current = player
            if (current != null && state.url == url) {
                if (current.playWhenReady) current.pause() else {
                    if (current.playbackState == Player.STATE_ENDED) current.seekTo(0)
                    current.play()
                }
                return
            }
            release()
            state = ParagraphAudioState(url = url, loading = true)
            val created = ExoPlayer.Builder(appContext).build()
            player = created
            created.setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true,
            )
            created.setHandleAudioBecomingNoisy(true)
            created.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (this@ParagraphAudioPlayer.player !== player) return
                    publishState(player)
                    updatePositionPolling(player)
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (this@ParagraphAudioPlayer.player === created) fail(url, error)
                }
            })
            created.setMediaItem(MediaItem.fromUri(url))
            created.prepare()
            created.play()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(url, error)
        }
    }

    /** Seek to an absolute playback position in milliseconds. */
    fun seekTo(positionMs: Long) {
        val current = player ?: return
        if (!current.isCurrentMediaItemSeekable) return
        val duration = current.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        val target = positionMs.coerceIn(0L, duration)
        current.seekTo(target)
        state = state.copy(positionMs = target, durationMs = duration, seekable = true)
    }

    private fun publishState(player: Player) {
        state = state.withPlaybackSnapshot(
            playing = player.isPlaying,
            loading = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition,
            durationMs = player.duration,
            seekable = player.isCurrentMediaItemSeekable,
        )
    }

    private fun updatePositionPolling(player: Player) {
        playerHandler.removeCallbacks(positionUpdater)
        if (player.isPlaying) playerHandler.postDelayed(positionUpdater, POSITION_UPDATE_INTERVAL_MS)
    }

    private fun fail(url: String, error: Throwable) {
        logError("AppTag.ParagraphAudioPlayer playback", error)
        release()
        state = ParagraphAudioState(failedUrl = url)
    }

    fun release() {
        playerHandler.removeCallbacks(positionUpdater)
        val released = player
        player = null
        released?.release()
        state = ParagraphAudioState()
    }

    private companion object {
        const val POSITION_UPDATE_INTERVAL_MS = 250L
    }
}
