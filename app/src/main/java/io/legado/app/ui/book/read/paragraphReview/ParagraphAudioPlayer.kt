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

/** 仅当 URL 匹配时优先使用播放器取得的时长，否则回退到服务端提供的秒数。 */
internal fun ParagraphAudioState.displayDurationMs(url: String, metadataSeconds: Int): Long =
    if (this.url == url && durationMs > 0L) durationMs
    else metadataSeconds.coerceAtLeast(0).toLong() * MILLIS_PER_SECOND

/** 向界面发布前将未知时长归零；进度不得为负，仅在时长有效时限制上界并允许定位。 */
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

/** 单页面仅持有一个短配音播放器；宿主停止或离开组合时由调用方释放，释放时取消进度轮询。 */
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
    /** 同一 URL 切换暂停与播放；更换 URL 时先释放旧播放器，播放结束后重播从头开始。 */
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

    /** 跳转到毫秒表示的绝对位置；仅在可定位且时长有效时执行，并将位置限制在音频范围内。 */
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
    /** 取消主线程进度回调、释放播放器并清空界面状态；允许重复调用。 */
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
