package io.legado.app.service

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import androidx.media.AudioFocusRequestCompat
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.R
import io.legado.app.base.BaseService
import io.legado.app.constant.AppConst
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.NotificationId
import io.legado.app.constant.Status
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.MediaHelp
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.help.glide.ImageLoader
import io.legado.app.model.AudioPlay
import io.legado.app.model.BookCover
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.analyzeRule.AnalyzeUrl.Companion.getMediaSource
import io.legado.app.receiver.MediaButtonReceiver
import io.legado.app.ui.book.audio.AudioPlayActivity
import io.legado.app.utils.activityPendingIntent
import io.legado.app.utils.broadcastPendingIntent
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.postEvent
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.servicePendingIntent
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import splitties.init.appCtx
import splitties.systemservices.audioManager
import splitties.systemservices.notificationManager
import splitties.systemservices.powerManager
import splitties.systemservices.wifiManager

/**
 * 音频播放服务
 */
class AudioPlayService : BaseService(),
    AudioManager.OnAudioFocusChangeListener,
    Player.Listener {

    companion object {
        @JvmStatic
        var isRun = false
            private set

        @JvmStatic
        var pause = true
            private set

        @JvmStatic
        var timeMinute: Int = 0

        @JvmStatic
        var playSpeed: Float = 1f

        var url: String = ""
            private set

        private const val MEDIA_SESSION_ACTIONS = (PlaybackStateCompat.ACTION_PLAY
                or PlaybackStateCompat.ACTION_PAUSE
                or PlaybackStateCompat.ACTION_PLAY_PAUSE
                or PlaybackStateCompat.ACTION_SEEK_TO
                or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                or PlaybackStateCompat.ACTION_SKIP_TO_NEXT)

        private const val APP_ACTION_STOP = "Stop"
        private const val APP_ACTION_TIMER = "Timer"
    }

    private val useWakeLock = AppConfig.audioPlayUseWakeLock
    private val wakeLock by lazy {
        powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "legado:AudioPlayService")
            .apply {
                this.setReferenceCounted(false)
            }
    }
    private val wifiLock by lazy {
        @Suppress("DEPRECATION")
        wifiManager?.createWifiLock(WIFI_MODE_FULL_HIGH_PERF, "legado:AudioPlayService")?.apply {
            setReferenceCounted(false)
        }
    }
    private val mFocusRequest: AudioFocusRequestCompat by lazy {
        MediaHelp.buildAudioFocusRequestCompat(this)
    }
    private val exoPlayer: ExoPlayer by lazy {
        ExoPlayerHelper.createHttpExoPlayer(this)
    }
    private val mediaSessionCompat by lazy {
        MediaSessionCompat(this, "readAloud")
    }
    private var broadcastReceiver: BroadcastReceiver? = null
    private var needResumeOnAudioFocusGain = false
    private var playerBinding: AudioPlay.PlaybackBinding? = null
    private var prepareJob: Coroutine<*>? = null
    private var mediaBound = false
    /** A seek submitted while the previous media is still preparing must survive the rebuild. */
    private var pendingSeekPosition: Pair<AudioPlay.PlaybackBinding, Int>? = null

    /** Capture before stop/release, never after ExoPlayer has reset its timeline. */
    private fun savePlayerProgress() {
        if (!mediaBound) return
        val binding = playerBinding ?: return
        val sample = exoPlayer.currentPosition.coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        if (AudioPlay.playerProgress(binding, sample, force = true)) position = sample
    }

    private fun targetsPlayer(intent: Intent): Boolean =
        AudioPlay.targetsPlayer(playerBinding,
            if (intent.hasExtra("audioGeneration")) intent.getLongExtra("audioGeneration", -1L) else null)

    private var position = AudioPlay.book?.durChapterPos ?: 0
    private var dsJob: Job? = null
    private var upNotificationJob: Coroutine<*>? = null
    private var upPlayProgressJob: Job? = null
    private var lastBufferedPosition = -1
    private var lastDuration = -1
    private var lastMediaSessionUpdate = 0L
    private var cover: Bitmap =
        BitmapFactory.decodeResource(appCtx.resources, R.drawable.icon_read_book)

    override fun onCreate() {
        super.onCreate()
        isRun = true
        exoPlayer.addListener(this)
        AudioPlay.registerService(this)
        initMediaSession()
        initBroadcastReceiver()
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
        doDs()
        execute {
            ImageLoader
                .loadBitmap(this@AudioPlayService, AudioPlay.book?.let { BookCover.getDisplayCover(it) })
                .submit()
                .get()
        }.onSuccess {
            if (it.width > 16 && it.height > 16) {
                cover = it
                upMediaMetadata()
                upAudioPlayNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.action?.let { action ->
            when (action) {
                IntentAction.play, IntentAction.playNew -> {
                    savePlayerProgress()
                    prepareJob?.cancel()
                    playerBinding?.let(AudioPlay::releasePlayer)
                    playerBinding = null
                    mediaBound = false
                    exoPlayer.stop()
                    upPlayProgressJob?.cancel()
                    position = when (action) {
                        IntentAction.playNew -> 0
                        else -> AudioPlay.book?.durChapterPos ?: 0
                    }
                    playerBinding = AudioPlay.playbackBinding()
                    playerBinding?.let(AudioPlay::bindPlayer)
                    url = AudioPlay.durPlayUrl
                    if (playSpeed != 1f) {
                        upSpeed(playSpeed)
                    }
                    upMediaSessionPlaybackState(PlaybackStateCompat.STATE_BUFFERING)
                    play()
                }

                IntentAction.stopPlay -> if (targetsPlayer(intent)) stopPlayback()

                IntentAction.pause -> pause()
                IntentAction.resume -> resume()
                IntentAction.prev -> AudioPlay.prev()
                IntentAction.next -> AudioPlay.next()
                IntentAction.setSpeed -> upSpeed(intent.getFloatExtra("speed", 1f))
                IntentAction.addTimer -> addTimer()
                IntentAction.setTimer -> setTimer(intent.getIntExtra("minute", 0))
                IntentAction.adjustProgress -> {
                    val selected = AudioPlay.playbackBinding()
                    if (!intent.hasExtra("audioGeneration") ||
                        selected?.key?.generation == intent.getLongExtra("audioGeneration", -1L)) {
                        adjustProgress(intent.getIntExtra("position", position))
                    }
                }

                IntentAction.stop -> {
                    if (targetsPlayer(intent)) {
                        stopPlayback()
                        stopSelf()
                    }
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /** Keep the final sample ahead of release, independently of lifecycle scope cancellation. */
    private fun destroyPlayer() {
        savePlayerProgress()
        prepareJob?.cancel()
        upPlayProgressJob?.cancel()
        playerBinding?.let(AudioPlay::releasePlayer)
        playerBinding = null
        mediaBound = false
        exoPlayer.release()
    }

    override fun onDestroy() {
        destroyPlayer()
        if (!pause) {
            AudioPlay.flushReadTime()
        }
        super.onDestroy()
        releaseWakeLocks()
        isRun = false
        abandonFocus()
        mediaSessionCompat.release()
        unregisterReceiver(broadcastReceiver)
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
        AudioPlay.status = Status.STOP
        postEvent(EventBus.AUDIO_STATE, Status.STOP)
        AudioPlay.unregisterService()
        upNotificationJob?.invokeOnCompletion {
            notificationManager.cancel(NotificationId.AudioPlayService)
        }
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLocks() {
        if (!useWakeLock) return
        if (!wakeLock.isHeld) wakeLock.acquire()
        wifiLock?.let { lock ->
            if (!lock.isHeld) lock.acquire()
        }
    }

    private fun releaseWakeLocks() {
        if (!useWakeLock) return
        if (wakeLock.isHeld) wakeLock.release()
        wifiLock?.let { lock ->
            if (lock.isHeld) lock.release()
        }
    }

    /** 停止播放后立即交还焦点和唤醒锁，服务仍保留供通知栏继续操作。 */
    private fun stopPlayback() {
        savePlayerProgress()
        prepareJob?.cancel()
        playerBinding?.let(AudioPlay::releasePlayer)
        playerBinding = null
        mediaBound = false
        AudioPlay.flushReadTime()
        pause = true
        needResumeOnAudioFocusGain = false
        exoPlayer.stop()
        releaseWakeLocks()
        abandonFocus()
        upPlayProgressJob?.cancel()
        AudioPlay.status = Status.STOP
        upMediaSessionPlaybackState(PlaybackStateCompat.STATE_STOPPED)
        postEvent(EventBus.AUDIO_STATE, Status.STOP)
        upAudioPlayNotification()
    }

    /**
     * 播放音频
     */
    @OptIn(UnstableApi::class)
    private fun play() {
        val binding = playerBinding ?: return
        if (!AudioPlay.isCurrent(binding)) return
        if (!requestFocus()) {
            AudioPlay.upLoading(false)
            pause()
            return
        }
        acquireWakeLocks()
        pause = false
        AudioPlay.markReadStart()
        upAudioPlayNotification()
        val book = binding.book
        val chapter = AudioPlay.durChapter
        val startPosition = position
        val pendingSeek = pendingSeekPosition?.takeIf { it.first.key == binding.key }
        val explicitSeekPosition = pendingSeek?.second
        val requestedUrl = url
        prepareJob?.cancel()
        AudioPlay.status = Status.STOP
        postEvent(EventBus.AUDIO_STATE, Status.STOP)
        upPlayProgressJob?.cancel()
        // Rule scripts and media-source preparation run on IO; ExoPlayer stays on Main.
        prepareJob = execute(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val playCacheEnabled = AppConfig.audioPlayCacheEnabled
            val cachedUrl = chapter?.let { CacheManifestHelper.cachedMediaUrl(book, it) }
            val playUrl = cachedUrl ?: requestedUrl
            val isPlaylist = playUrl.isJsonArray()
            val mediaSource = if (isPlaylist) {
                ExoPlayerHelper.getMediaSource(this@AudioPlayService, playUrl, book,
                    writable = playCacheEnabled)
            } else {
                AnalyzeUrl(playUrl, source = binding.source, ruleData = book,
                    chapter = chapter, coroutineContext = coroutineContext)
                    .getMediaSource(this@AudioPlayService, book, playCacheEnabled)
            }
            val skipStartMs = book.getOpenCredits() * 1000L
            val playtime = explicitSeekPosition?.toLong()
                ?: if (startPosition == 0 || isPlaylist) skipStartMs else startPosition.toLong()
            mediaSource to playtime
        }.onSuccess { (mediaSource, playtime) ->
            if (playerBinding !== binding || !AudioPlay.isCurrent(binding) || pause) return@onSuccess
            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.playWhenReady = true
            exoPlayer.seekTo(playtime)
            if (pendingSeekPosition == pendingSeek) pendingSeekPosition = null
            mediaBound = true
            exoPlayer.prepare()
        }.onError {
            if (playerBinding !== binding || !AudioPlay.isCurrent(binding)) return@onError
            AppLog.put("播放出错\n${it.localizedMessage}", it)
            toastOnUi("$url ${it.localizedMessage}")
            stopSelf()
        }.apply { start() }
    }

    /**
     * 暂停播放
     */
    private fun pause(abandonFocus: Boolean = true) {
        releaseWakeLocks()
        try {
            prepareJob?.cancel()
            AudioPlay.flushReadTime()
            pause = true
            if (abandonFocus) {
                needResumeOnAudioFocusGain = false
                abandonFocus()
            }
            upPlayProgressJob?.cancel()
            savePlayerProgress()
            if (exoPlayer.playWhenReady) exoPlayer.pause()
            upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PAUSED)
            AudioPlay.status = Status.PAUSE
            postEvent(EventBus.AUDIO_STATE, Status.PAUSE)
            upAudioPlayNotification()
        } catch (e: Exception) {
            e.printOnDebug()
        }
    }

    /**
     * 恢复播放
     */
    private fun resume() {
        needResumeOnAudioFocusGain = false
        try {
            if (url.isEmpty()) {
                AudioPlay.loadOrUpPlayUrl()
                return
            }
            if (!mediaBound || exoPlayer.playbackState == Player.STATE_IDLE) {
                // 如果播放器处于空闲状态，重新开始播放
                playerBinding = AudioPlay.playbackBinding()
                playerBinding?.let(AudioPlay::bindPlayer)
                position = AudioPlay.durChapterPos
                play()
                return
            }
            if (!requestFocus()) {
                pause()
                return
            }
            acquireWakeLocks()
            AudioPlay.markReadStart()
            pause = false
            if (!exoPlayer.isPlaying) {
                exoPlayer.play()
            }
            upPlayProgress()
            AudioPlay.status = Status.PLAY
            postEvent(EventBus.AUDIO_STATE, Status.PLAY)
            upAudioPlayNotification()
        } catch (e: Exception) {
            e.printOnDebug()
            stopSelf()
        }
    }

    /**
     * 播放器时长（毫秒），拿不到有效时长时返回 0
     *
     * 没有索引的媒体（如 ADTS `.aac`）若 ExoPlayer 估不出时长会返回 [C.TIME_UNSET]，
     * 直接 `toInt()` 得到的是 1 —— 进度条 max 被设成 1，等于永远没有进度、一拖就回到开头。
     */
    private fun validDurationMs(): Int {
        val duration = exoPlayer.duration
        return if (duration in 1..Int.MAX_VALUE.toLong()) duration.toInt() else 0
    }

    /**
     * 调节进度
     */
    private fun adjustProgress(position: Int) {
        val selected = AudioPlay.playbackBinding() ?: return
        val bound = playerBinding ?: return
        if (selected.key.bookUrl != bound.key.bookUrl || selected.key.chapterIndex != bound.key.chapterIndex) return
        playerBinding = selected
        AudioPlay.bindPlayer(selected)
        if (!mediaBound) {
            // A seek invalidates the in-flight prepare; rebuild it with the requested offset.
            this.position = position
            pendingSeekPosition = selected to position
            prepareJob?.cancel()
            if (!pause) play()
            return
        }
        if (!exoPlayer.isCurrentMediaItemSeekable) {
            // Reject the offset, but retain a valid token and restore the real player position.
            savePlayerProgress()
            if (!pause) upPlayProgress()
            return
        }
        this.position = position
        exoPlayer.seekTo(position.toLong())
        savePlayerProgress()
        if (!pause) upPlayProgress()
    }

    /**
     * 调节速度
     */
    @SuppressLint(value = ["ObsoleteSdkInt"])
    private fun upSpeed(speed: Float) {
        kotlin.runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                playSpeed = speed
                exoPlayer.setPlaybackSpeed(playSpeed)
                postEvent(EventBus.AUDIO_SPEED, playSpeed)
            }
        }
    }

    /**
     * 播放状态监控
     */
    override fun onPlaybackStateChanged(playbackState: Int) {
        super.onPlaybackStateChanged(playbackState)
        val binding = playerBinding ?: return
        if (!mediaBound || !AudioPlay.isCurrent(binding)) return
        when (playbackState) {
            Player.STATE_IDLE -> {
                // 空闲
            }

            Player.STATE_BUFFERING -> {
                // 缓冲中
            }

            Player.STATE_READY -> {
                // 准备好
                AudioPlay.upLoading(false)
                if (exoPlayer.playWhenReady) {
                    AudioPlay.status = Status.PLAY
                    postEvent(EventBus.AUDIO_STATE, Status.PLAY)
                } else {
                    AudioPlay.status = Status.PAUSE
                    postEvent(EventBus.AUDIO_STATE, Status.PAUSE)
                }
                val duration = validDurationMs()
                lastDuration = duration
                if (duration > 0) {
                    postEvent(EventBus.AUDIO_SIZE, duration)
                    AudioPlay.saveDurChapter(duration.toLong())
                }
                upMediaMetadata()
                if (exoPlayer.playWhenReady) {
                    upPlayProgress()
                } else {
                    upPlayProgressJob?.cancel()
                }
            }

            Player.STATE_ENDED -> {
                // 结束
                upPlayProgressJob?.cancel()
                val end = validDurationMs().takeIf { it > 0 } ?: exoPlayer.currentPosition.toInt()
                AudioPlay.playerProgress(binding, end, force = true)
                AudioPlay.next()
            }
        }
        upAudioPlayNotification()
    }

    private fun upMediaMetadata() {
        val metadata = MediaMetadataCompat.Builder()
            .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
            .putText(MediaMetadataCompat.METADATA_KEY_TITLE, AudioPlay.durChapter?.title ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ARTIST, AudioPlay.book?.name ?: "null")
            .putText(MediaMetadataCompat.METADATA_KEY_ALBUM, AudioPlay.book?.author ?: "null")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, validDurationMs().toLong())
            .build()
        mediaSessionCompat.setMetadata(metadata)
    }

    /**
     * 播放错误事件
     */
    override fun onPlayerError(error: PlaybackException) {
        super.onPlayerError(error)
        stopPlayback()
        AudioPlay.upLoading(false)
        val errorMsg = "音频播放出错\n${error.errorCodeName} ${error.errorCode}"
        AppLog.put(errorMsg, error)
        toastOnUi(errorMsg)
    }

    private fun setTimer(minute: Int) {
        timeMinute = minute
        doDs()
    }

    private fun addTimer() {
        if (timeMinute == 180) {
            timeMinute = 0
        } else {
            timeMinute += 10
            if (timeMinute > 180) timeMinute = 180
        }
        doDs()
    }

    /**
     * 定时
     */
    private fun doDs() {
        postEvent(EventBus.AUDIO_DS, timeMinute)
        upAudioPlayNotification()
        dsJob?.cancel()
        dsJob = null
        if (timeMinute <= 0) return
        dsJob = lifecycleScope.launch {
            while (isActive && timeMinute > 0) {
                delay(60000)
                if (pause) continue
                timeMinute--
                postEvent(EventBus.AUDIO_DS, timeMinute)
                if (timeMinute == 0) {
                    AudioPlay.stop()
                    break
                }
                upAudioPlayNotification()
            }
        }
    }

    /**
     * 每隔0.5秒发送播放进度
     */
    private fun upPlayProgress() {
        upPlayProgressJob?.cancel()
        upPlayProgressJob = lifecycleScope.launch {
            val skipEnds = playerBinding?.book?.getCloseCredits() ?: 0
            while (isActive) {
                val durP = exoPlayer.currentPosition
                //更新buffer位置
                val binding = playerBinding ?: break
                if (!AudioPlay.playerProgress(binding, durP.toInt(), force = false)) break
                val bufferedPosition = exoPlayer.bufferedPosition.toInt()
                if (bufferedPosition != lastBufferedPosition) {
                    lastBufferedPosition = bufferedPosition
                    postEvent(EventBus.AUDIO_BUFFER_PROGRESS, bufferedPosition)
                }
                postEvent(EventBus.AUDIO_PROGRESS, AudioPlay.durChapterPos)
                val duration = validDurationMs()
                if (duration > 0 && duration != lastDuration) {
                    lastDuration = duration
                    postEvent(EventBus.AUDIO_SIZE, duration)
                }
                val now = System.currentTimeMillis()
                if (now - lastMediaSessionUpdate >= 1000L) {
                    lastMediaSessionUpdate = now
                    upMediaSessionPlaybackState(PlaybackStateCompat.STATE_PLAYING)
                }
                //更新歌词
                AudioPlay.callback?.upLyricP(durP.toInt())
                // === 添加片尾跳过检查 ===
                if (skipEnds > 0 && duration > 0) {
                    val skipThreshold = duration - (skipEnds * 1000L)
                    if (durP >= skipThreshold) {
                        //同Player.STATE_ENDED
                        upPlayProgressJob?.cancel()
                        AudioPlay.playerProgress(binding, duration, force = true)
                        pause = true
                        AudioPlay.next()
                    }
                }
                delay(if (AudioPlay.callback != null) 500 else 1000)
            }
        }
    }

    /**
     * 更新媒体状态
     */
    private fun upMediaSessionPlaybackState(state: Int) {
        mediaSessionCompat.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(MEDIA_SESSION_ACTIONS)
                .setState(state, exoPlayer.currentPosition, 1f)
                .setBufferedPosition(exoPlayer.bufferedPosition)
                .addCustomAction(
                    APP_ACTION_STOP,
                    getString(R.string.stop),
                    R.drawable.ic_stop_black_24dp
                )
                .addCustomAction(
                    APP_ACTION_TIMER,
                    getString(R.string.set_timer),
                    R.drawable.ic_time_add_24dp
                )
                .build()
        )
    }

    /**
     * 初始化MediaSession, 注册多媒体按钮
     */
    @SuppressLint("UnspecifiedImmutableFlag")
    private fun initMediaSession() {
        mediaSessionCompat.setFlags(
            MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        mediaSessionCompat.setCallback(object : MediaSessionCompat.Callback() {
            override fun onSeekTo(pos: Long) {
                //同 adjustProgress：不可 seek 的媒体上 seekTo 只会落到 0
                if (!exoPlayer.isCurrentMediaItemSeekable) return
                AudioPlay.adjustProgress(pos.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            }

            override fun onMediaButtonEvent(mediaButtonEvent: Intent): Boolean {
                return MediaButtonReceiver.handleIntent(this@AudioPlayService, mediaButtonEvent)
            }

            override fun onPlay() = resume()

            override fun onPause() = pause()

            override fun onCustomAction(action: String?, extras: Bundle?) {
                action ?: return

                when (action) {
                    APP_ACTION_STOP -> { stopPlayback(); stopSelf() }
                    APP_ACTION_TIMER -> addTimer()
                }
            }

            override fun onSkipToPrevious() {
                super.onSkipToPrevious()
                AudioPlay.prev()
            }

            override fun onSkipToNext() {
                super.onSkipToNext()
                AudioPlay.next()
            }

        })
        mediaSessionCompat.setMediaButtonReceiver(
            broadcastPendingIntent<MediaButtonReceiver>(Intent.ACTION_MEDIA_BUTTON)
        )
        mediaSessionCompat.isActive = true
    }

    /**
     * 断开耳机监听
     */
    private fun initBroadcastReceiver() {
        broadcastReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY == intent.action) {
                    pause()
                }
            }
        }
        val intentFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        registerReceiver(broadcastReceiver, intentFilter)
    }

    /**
     * 音频焦点变化
     */
    override fun onAudioFocusChange(focusChange: Int) {
        if (AppConfig.ignoreAudioFocus) {
            AppLog.put("忽略音频焦点处理(有声)")
            return
        }
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (needResumeOnAudioFocusGain) {
                    AppLog.put("音频焦点获得,继续播放")
                    needResumeOnAudioFocusGain = false
                    resume()
                } else {
                    AppLog.put("音频焦点获得")
                }
            }

            AudioManager.AUDIOFOCUS_LOSS -> {
                AppLog.put("音频焦点丢失,暂停播放")
                pause()
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                AppLog.put("音频焦点暂时丢失并会很快再次获得,暂停播放")
                if (!pause) {
                    needResumeOnAudioFocusGain = true
                    pause(false)
                }
            }

            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // 短暂丢失焦点，这种情况是被其他应用申请了短暂的焦点希望其他声音能压低音量（或者关闭声音）凸显这个声音（比如短信提示音），
                AppLog.put("音频焦点短暂丢失,不做处理")
            }
        }
    }

    private fun createNotification(): NotificationCompat.Builder {
        var nTitle: String = when {
            pause -> getString(R.string.audio_pause)
            timeMinute in 1..60 -> getString(
                R.string.playing_timer,
                timeMinute
            )

            else -> getString(R.string.audio_play_t)
        }
        nTitle += ": ${AudioPlay.book?.name}"
        var nSubtitle = AudioPlay.durChapter?.title
        if (nSubtitle.isNullOrEmpty()) {
            nSubtitle = getString(R.string.audio_play_s)
        }
        val builder = NotificationCompat
            .Builder(this@AudioPlayService, AppConst.channelIdReadAloud)
            .setSmallIcon(R.drawable.ic_volume_up)
            .setSubText(getString(R.string.audio))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentTitle(nTitle)
            .setContentText(nSubtitle)
            .setContentIntent(
                activityPendingIntent<AudioPlayActivity>("activity")
            )
        builder.setLargeIcon(cover)
        builder.addAction(
            R.drawable.ic_skip_previous,
            getString(R.string.previous),
            servicePendingIntent<AudioPlayService>(IntentAction.prev)
        )
        if (pause) {
            builder.addAction(
                R.drawable.ic_play_24dp,
                getString(R.string.resume),
                servicePendingIntent<AudioPlayService>(IntentAction.resume)
            )
        } else {
            builder.addAction(
                R.drawable.ic_pause_24dp,
                getString(R.string.pause),
                servicePendingIntent<AudioPlayService>(IntentAction.pause)
            )
        }
        builder.addAction(
            R.drawable.ic_skip_next,
            getString(R.string.next),
            servicePendingIntent<AudioPlayService>(IntentAction.next)
        )
        builder.addAction(
            R.drawable.ic_stop_black_24dp,
            getString(R.string.stop),
            servicePendingIntent<AudioPlayService>(IntentAction.stop)
        )
        builder.addAction(
            R.drawable.ic_time_add_24dp,
            getString(R.string.set_timer),
            servicePendingIntent<AudioPlayService>(IntentAction.addTimer)
        )
        builder.setStyle(
            androidx.media.app.NotificationCompat.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2)
                .setMediaSession(mediaSessionCompat.sessionToken)
        )
        builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        return builder
    }

    private fun upAudioPlayNotification() {
        upNotificationJob = execute {
            try {
                val notification = createNotification()
                notificationManager.notify(NotificationId.AudioPlayService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建音频播放通知出错,${e.localizedMessage}", e, true)
            }
        }
    }

    /**
     * 更新通知
     */
    override fun startForegroundNotification() {
        execute {
            try {
                val notification = createNotification()
                startForeground(NotificationId.AudioPlayService, notification.build())
            } catch (e: Exception) {
                AppLog.put("创建音频播放通知出错,${e.localizedMessage}", e, true)
                //创建通知出错不结束服务就会崩溃,服务必须绑定通知
                stopSelf()
            }
        }
    }

    /**
     * 请求音频焦点
     * @return 音频焦点
     */
    private fun requestFocus(): Boolean {
        if (AppConfig.ignoreAudioFocus) {
            return true
        }
        return MediaHelp.requestFocus(mFocusRequest)
    }

    /**
     * 放弃音频焦点
     */
    private fun abandonFocus() {
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(this)
    }

}
