package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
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
    /** 播放器真实的 playWhenReady；缓冲或暂停时仍需据此决定主按钮是暂停还是继续。 */
    val playWhenReady: Boolean = false,
    /** 已自然播放到末尾；ExoPlayer 此时可能仍保留 playWhenReady=true，不能据此显示暂停。 */
    val ended: Boolean = false,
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
    playWhenReady: Boolean = playing,
    ended: Boolean = false,
): ParagraphAudioState {
    val validDuration = durationMs.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
    val validPosition = positionMs.coerceAtLeast(0L)
    return copy(
        playing = playing && !loading,
        loading = loading,
        positionMs = if (validDuration > 0L) validPosition.coerceAtMost(validDuration) else validPosition,
        durationMs = validDuration,
        seekable = seekable && validDuration > 0L,
        playWhenReady = playWhenReady,
        ended = ended,
    )
}

/** 播放条主按钮动作：按真实 playWhenReady 判定，但自然结束态固定为继续/从头播放。 */
internal enum class ParagraphAudioToggleAction { PAUSE, RESUME }

/** 缓冲中暂停或自然结束后都显示继续播放，不得用 isPlaying/loading 或结束残留的 playWhenReady 替代。 */
internal fun paragraphAudioToggleAction(state: ParagraphAudioState): ParagraphAudioToggleAction =
    if (state.url != null && state.playWhenReady && !state.ended) ParagraphAudioToggleAction.PAUSE
    else ParagraphAudioToggleAction.RESUME

/**
 * 单页面仅持有一个短配音播放器；宿主停止或离开组合时由调用方释放，释放时取消进度轮询。
 *
 * 连续播放只响应真实播放器的 `STATE_ENDED` 与当前有效令牌：手动暂停不触发，播放失败不自动跳项，
 * 也不越过失败项续播。队列只反映调用方提供的已加载可见配音，更新队列不会触发播放。
 */
@OptIn(UnstableApi::class)
internal class ParagraphAudioPlayer(
    context: Context,
    private val logError: (String, Throwable) -> Unit,
) {
    private val appContext = context.applicationContext
    private val playerHandler = Handler(Looper.getMainLooper())
    private val queue = ParagraphAudioQueue()
    private var player: ExoPlayer? = null
    // 每次实际开始/重播递增；旧播放器的回调令牌不匹配时全部忽略。
    private var playbackToken = 0L
    private val positionUpdater = object : Runnable {
        override fun run() {
            val current = player ?: return
            if (!current.isPlaying) return
            publishState(current)
            playerHandler.postDelayed(this, POSITION_UPDATE_INTERVAL_MS)
        }
    }

    private val mutableAudioState = mutableStateOf(ParagraphAudioState())
    // 上层只传递这个稳定持有器，完整快照只由配音叶子读取。
    val snapshots: State<ParagraphAudioState> = mutableAudioState
    private var state by mutableAudioState
    /**
     * 用户连续播放开关，可由 Route 直接读取并展示；只在配音自然结束时读取。
     * 它是用户偏好而非播放会话状态，`release()` 不会擅自关闭，由调用方决定是否持久化。
     */
    var continuousEnabled by mutableStateOf(false)
        private set

    /** 用当前列表的已加载可见配音替换续播队列；正在播放的曲目不被中断或重启。 */
    fun updateQueue(tracks: List<ParagraphAudioTrack>) {
        queue.updateQueue(tracks)
    }

    /** 开关只影响后续自然结束事件；关闭后重新开启不能复活已经消费的结束事件。 */
    fun setContinuous(enabled: Boolean) {
        if (continuousEnabled == enabled) return
        continuousEnabled = enabled
    }

    /** 同一 URL 切换暂停与播放；更换 URL 时先释放旧播放器，播放结束后重播从头开始。 */
    fun toggle(url: String) {
        val current = player
        if (current != null && state.url == url) {
            try {
                if (current.playbackState == Player.STATE_ENDED) {
                    // 自然结束后 ExoPlayer 的 playWhenReady 可能仍为 true，重播必须开启新令牌。
                    current.seekTo(0)
                    // 先把播放器带离 ENDED，再换新令牌，避免 seek 期间的旧状态误触续播。
                    playbackToken = queue.onManualStart(url)
                    current.play()
                    state = state.copy(playWhenReady = true, ended = false)
                } else if (current.playWhenReady) {
                    current.pause()
                    state = state.copy(playing = false, playWhenReady = false, ended = false)
                } else {
                    current.play()
                    state = state.copy(playWhenReady = true, ended = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(playbackToken, url, error)
            }
            return
        }
        startPlayback(url, automatic = false)
    }

    /**
     * 手动点击走 [automatic] = false（会清除该 URL 的失败记录）；自然结束续播走 true。
     * 新播放器创建失败时保留队列并记录失败项，由用户手动点击重试，不自动跳到后面的曲目。
     */
    private fun startPlayback(url: String, automatic: Boolean) {
        stopPlayback()
        val token = if (automatic) queue.onAutomaticStart(url) else queue.onManualStart(url)
        playbackToken = token
        try {
            state = ParagraphAudioState(url = url, loading = true, playWhenReady = true)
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
                    if (this@ParagraphAudioPlayer.player !== player || playbackToken == 0L) return
                    publishState(player)
                    updatePositionPolling(player)
                    if (player.playbackState == Player.STATE_ENDED && player.playWhenReady) {
                        // 暂停后拖到末尾不续播；令牌保证一次自然结束只消费一次，重复事件或停用后再开启均不会二次续播。
                        val nextUrl = queue.onEnded(playbackToken, continuousEnabled)
                        if (nextUrl != null) startPlayback(nextUrl, automatic = true)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (this@ParagraphAudioPlayer.player === created && playbackToken != 0L) {
                        fail(playbackToken, url, error)
                    }
                }
            })
            created.setMediaItem(MediaItem.fromUri(url))
            created.prepare()
            created.play()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            fail(token, url, error)
        }
    }

    /** 跳转到毫秒表示的绝对位置；仅在可定位且时长有效时执行，并将位置限制在音频范围内。 */
    fun seekTo(positionMs: Long) {
        val current = player ?: return
        if (!current.isCurrentMediaItemSeekable) return
        val duration = current.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: return
        val target = positionMs.coerceIn(0L, duration)
        val wasEnded = current.playbackState == Player.STATE_ENDED
        current.seekTo(target)
        // 从已结束状态拖回有效进度视为手动重新开始，换令牌后再次自然结束仍可续播。
        if (wasEnded && target < duration) {
            state.url?.let { playbackToken = queue.onManualStart(it) }
        }
        val endedAfterSeek = if (wasEnded && target < duration) false
        else current.playbackState == Player.STATE_ENDED
        state = state.copy(
            positionMs = target,
            durationMs = duration,
            seekable = true,
            ended = endedAfterSeek,
        )
    }

    private fun publishState(player: Player) {
        val ended = player.playbackState == Player.STATE_ENDED
        state = state.withPlaybackSnapshot(
            playing = player.isPlaying,
            loading = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition,
            durationMs = player.duration,
            seekable = player.isCurrentMediaItemSeekable,
            playWhenReady = player.playWhenReady,
            ended = ended,
        )
    }

    private fun updatePositionPolling(player: Player) {
        playerHandler.removeCallbacks(positionUpdater)
        if (player.isPlaying) playerHandler.postDelayed(positionUpdater, POSITION_UPDATE_INTERVAL_MS)
    }

    private fun fail(token: Long, url: String, error: Throwable) {
        if (token == 0L || token != playbackToken) return
        logError("AppTag.ParagraphAudioPlayer playback", error)
        stopPlayback()
        // 失败只终止当前尝试并保留队列；不能调用 reset，否则用户手动重试成功后无法继续下一项。
        queue.onFailure(token, url)
        state = ParagraphAudioState(failedUrl = url)
    }

    private fun stopPlayback() {
        playerHandler.removeCallbacks(positionUpdater)
        playbackToken = 0L
        val released = player
        player = null
        released?.release()
    }

    /**
     * 取消主线程进度回调、释放播放器、清空队列与界面状态；允许重复调用。
     * 连续播放偏好保留，旧播放令牌失效，因此释放后不会残留任何自动续播。
     */
    fun release() {
        stopPlayback()
        queue.reset()
        state = ParagraphAudioState()
    }

    private companion object {
        const val POSITION_UPDATE_INTERVAL_MS = 250L
    }
}
