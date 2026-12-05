package io.legado.app.ui.book.read.page

import android.app.Activity
import android.app.Dialog
import android.content.ContextWrapper
import android.provider.Settings
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.ImageButton
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.data.entities.Book
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.isEpub
import io.legado.app.help.exoplayer.ExoPlayerHelper
import io.legado.app.model.ReadBook
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.model.localBook.EpubFile
import io.legado.app.ui.book.read.page.entities.column.VideoColumn
import io.legado.app.ui.book.read.page.provider.fitReaderVideo
import io.legado.app.utils.MD5Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * 正文视频的页面级会话。只共享“当前播放者”的弱引用，不借用 VideoPlay 的进度或播放器。
 *
 * 宿主在换页、滚出视口或隐藏时调用 [release]；自身另兜底处理 detach、后台与销毁。
 * 全屏仅把同一组视图移入 Dialog，不启动 Activity，也不把焦点变化当成后台。
 */
@OptIn(UnstableApi::class)
class ReaderVideoPlayer(private val host: FrameLayout) {
    companion object {
        private var active: WeakReference<ReaderVideoPlayer>? = null
        private const val MAX_SAVED_POSITIONS = 24
    }

    private val positions = LinkedHashMap<String, Long>()
    private var generation = 0L
    private var loadJob: Job? = null
    private var lifecycleOwner: LifecycleOwner? = null
    private var root: View? = null
    private var playerView: ReaderVideoPlayerView? = null
    private val gestureBrightness = ReaderVideoGestureBrightness<Window>(
        { it.attributes.screenBrightness },
        { window, value -> window.attributes = window.attributes.apply { screenBrightness = value } },
    )
    private var player: ExoPlayer? = null
    private var dialog: Dialog? = null
    private var currentKey: String? = null
    private val slotBounds = RectF()
    private val inlineBounds = RectF()
    private var videoSize = VideoSize.UNKNOWN
    private var currentColumn: VideoColumn? = null
    private var restoringInline = false
    private val finishInlineRestore = Runnable { restoringInline = false }
    private var muted = false
    private var releasing = false
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP || event == Lifecycle.Event.ON_DESTROY) release()
    }

    init {
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = release()
        })
    }

    val isFullScreen: Boolean get() = dialog != null

    /** 全屏系统栏切换会改变宿主尺寸；这不是正文换页或真正进入后台。 */
    val isChangingWindow: Boolean get() = isFullScreen || restoringInline

    /** 坐标是宿主内容坐标；由正文触摸分发先让播放器消费其矩形内的手势。 */
    fun contains(x: Float, y: Float): Boolean = root?.parent === host && inlineBounds.contains(x, y)

    /** 一个宿主只挂一个播放视图；新卡片播放前先释放其他页面的会话。 */
    fun play(column: VideoColumn, bounds: RectF) {
        val owner = host.findViewTreeLifecycleOwner() ?: return
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !host.isShown) return
        active?.get()?.takeIf { it !== this }?.release()
        release()
        active = WeakReference(this)
        lifecycleOwner = owner
        owner.lifecycle.addObserver(lifecycleObserver)
        slotBounds.set(bounds)
        inlineBounds.set(bounds)
        currentColumn = column
        column.setPlaybackActive(true)
        host.invalidate()
        currentKey = column.key
        val content = LayoutInflater.from(host.context)
            .inflate(R.layout.view_reader_video_player, host, false)
        root = content
        val videoView = content.findViewById<ReaderVideoPlayerView>(R.id.reader_video_player)
        playerView = videoView
        videoView.readGestureBrightness = {
            gestureBrightness.current() ?: (Settings.System.getInt(host.context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0.01f, 1f)
        }
        videoView.writeGestureBrightness = { gestureBrightness.set(it) }
        attachInline(content)
        updateMuteButton(content)
        videoView.findViewById<ImageButton>(R.id.reader_video_mute).setOnClickListener {
            muted = !muted
            player?.volume = if (muted) 0f else 1f
            updateMuteButton(content)
            playerView?.showController()
        }
        videoView.findViewById<ImageButton>(R.id.reader_video_fullscreen).setOnClickListener {
            if (isFullScreen) exitFullScreen() else enterFullScreen()
        }
        content.findViewById<Button>(R.id.reader_video_retry).setOnClickListener {
            load(column, owner)
        }
        load(column, owner)
    }

    private fun updateMuteButton(content: View) {
        content.findViewById<ImageButton>(R.id.reader_video_mute).apply {
            setImageResource(if (muted) R.drawable.ic_reader_video_muted else R.drawable.ic_volume_up)
            contentDescription = context.getString(
                if (muted) R.string.reader_video_unmute else R.string.reader_video_mute)
        }
    }

    private fun updateFullScreenButton(content: View) {
        content.findViewById<ImageButton>(R.id.reader_video_fullscreen).apply {
            setImageResource(if (isFullScreen) R.drawable.ic_reader_video_exit_fullscreen
                else R.drawable.ic_fullscreen)
            contentDescription = context.getString(if (isFullScreen) R.string.reader_video_exit_fullscreen
                else R.string.reader_video_fullscreen)
        }
        playerView?.showController()
    }

    private fun inlineWindow(): Window? {
        var context = host.context
        while (context is ContextWrapper) {
            if (context is Activity) return context.window
            val base = context.baseContext
            if (base === context) break
            context = base
        }
        return null
    }

    private fun attachInline(content: View) {
        gestureBrightness.bind(inlineWindow())
        (content.parent as? ViewGroup)?.removeView(content)
        host.addView(content, inlineLayoutParams())
    }

    private fun inlineLayoutParams(): FrameLayout.LayoutParams {
        val fit = fitReaderVideo(slotBounds.width(), slotBounds.height(), videoSize.width,
            videoSize.height, videoSize.pixelWidthHeightRatio)
        inlineBounds.set(slotBounds)
        if (fit != null) {
            inlineBounds.set(slotBounds.left + fit.left, slotBounds.top + fit.top,
                slotBounds.left + fit.left + fit.width, slotBounds.top + fit.top + fit.height)
        }
        return FrameLayout.LayoutParams(
            inlineBounds.width().roundToInt().coerceAtLeast(1),
            inlineBounds.height().roundToInt().coerceAtLeast(1),
        ).apply {
            leftMargin = inlineBounds.left.roundToInt()
            topMargin = inlineBounds.top.roundToInt()
        }
    }

    private fun load(column: VideoColumn, owner: LifecycleOwner) {
        val content = root ?: return
        savePosition()
        loadJob?.cancel()
        generation++
        val requestGeneration = generation
        playerView?.resetGestureInteraction()
        playerView?.player = null
        player?.release()
        player = null
        content.keepScreenOn = false
        content.findViewById<View>(R.id.reader_video_error).visibility = View.GONE
        // 捕获当前书/章节，避免 IO 解析回来后读到已经切换的全局阅读对象。
        val book = ReadBook.book?.copy()
        val chapter = column.textLine.textPage.textChapter.chapter.copy()
        val source = ReadBook.bookSource
        loadJob = owner.lifecycleScope.launch {
            try {
                val (request, mimeType) = withContext(Dispatchers.IO) {
                    val src = column.video.src
                    val explicitMimeType = column.video.mimeType?.takeIf { it.isNotBlank() }
                    if (book?.isEpub == true && Uri.parse(src).scheme == null && !src.startsWith("//")) {
                        // 包内 href 已由 EpubFile 按各 XHTML 基址解析，不能再与章节 URL 拼接。
                        ExoPlayerHelper.MediaRequest(exportEpubVideo(book, src), emptyMap()) to explicitMimeType
                    } else {
                        val analyze = AnalyzeUrl(
                            if (src.startsWith("//")) "https:$src" else src,
                            baseUrl = column.baseUrl,
                            source = source,
                            ruleData = book,
                            chapter = chapter,
                            coroutineContext = coroutineContext,
                        )
                        // getGlideUrl 与音频扩展共用私有 setCookie，保留临时 Cookie 的覆盖优先级。
                        val mediaRequest = ExoPlayerHelper.MediaRequest(analyze.url, analyze.getGlideUrl().headers.toMap())
                        // 显式标签 MIME 优先；无扩展名流可用书源 URL 选项 type 指定 m3u8 等类型。
                        mediaRequest to (explicitMimeType ?: ExoPlayerHelper.mimeTypeOfExtension(analyze.type))
                    }
                }
                if (generation != requestGeneration || root !== content || !host.isShown ||
                    !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) return@launch
                val mediaSource = withContext(Dispatchers.IO) {
                    ExoPlayerHelper.createVideoMediaSource(
                        host.context.applicationContext,
                        request.url,
                        request.headers,
                        mimeType = mimeType,
                        writable = false,
                    )
                }
                if (generation != requestGeneration || root !== content || !host.isShown ||
                    !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                ) return@launch
                // 媒体源已独立配置，避免播放器默认工厂再次初始化全局缓存或修改共享请求头。
                val exoPlayer = ExoPlayer.Builder(host.context.applicationContext).build()
                player = exoPlayer
                exoPlayer.setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                exoPlayer.setHandleAudioBecomingNoisy(true)
                exoPlayer.volume = if (muted) 0f else 1f
                exoPlayer.addListener(object : Player.Listener {
                    override fun onVideoSizeChanged(size: VideoSize) {
                        if (player !== exoPlayer) return
                        videoSize = size
                        if (content.parent === host) content.layoutParams = inlineLayoutParams()
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (player === exoPlayer) content.keepScreenOn = isPlaying
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (player === exoPlayer) {
                            AppLog.put("正文视频播放失败", error)
                            showError(content)
                        }
                    }
                })
                playerView?.player = exoPlayer
                exoPlayer.setMediaSource(mediaSource)
                positions[column.key]?.let { exoPlayer.seekTo(it) }
                exoPlayer.prepare()
                exoPlayer.playWhenReady = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == requestGeneration && root === content) {
                    AppLog.put("正文视频加载失败", e)
                    showError(content)
                }
            }
        }
    }

    /** 导出原始媒体流供本地数据源随机读取；独立目录随书籍缓存清理，不经过图片解码。 */
    private suspend fun exportEpubVideo(book: Book, src: String): String {
        val context = currentCoroutineContext()
        context.ensureActive()
        val href = src.substringBefore('#').substringBefore('?').removePrefix("/")
        val directory = File(BookHelp.getCacheDir(book), "reader_video")
        check(directory.isDirectory || directory.mkdirs()) { "无法创建正文视频缓存目录" }
        val suffix = href.substringAfterLast('/').substringAfterLast('.', "video")
            .takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) } ?: "video"
        val target = File(directory, "${MD5Utils.md5Encode(href)}.$suffix")
        if (target.isFile && target.length() > 0L) return Uri.fromFile(target).toString()
        // 独立临时文件配合重命名，取消或并行点击不能留下被下一次当成完整媒体的半文件。
        val temporary = File.createTempFile("reader-video-", ".tmp", directory)
        try {
            // getImage 使用 URLDecoder；包内文件名的加号是字面字符，不能被当成表单空格。
            val input = EpubFile.getImage(book, href.replace("+", "%2B"))
                ?: throw FileNotFoundException("EPUB 中找不到视频资源")
            input.use { from ->
                temporary.outputStream().use { to ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        context.ensureActive()
                        val read = from.read(buffer)
                        if (read < 0) break
                        to.write(buffer, 0, read)
                    }
                }
            }
            context.ensureActive()
            check(temporary.length() > 0L) { "EPUB 视频资源为空" }
            check(temporary.renameTo(target) || (target.isFile && target.length() > 0L)) {
                "无法保存正文视频缓存"
            }
            return Uri.fromFile(target).toString()
        } finally {
            temporary.delete()
        }
    }

    private fun showError(content: View) {
        player?.pause()
        content.keepScreenOn = false
        content.findViewById<TextView>(R.id.reader_video_message).setText(R.string.reader_video_error)
        content.findViewById<View>(R.id.reader_video_error).visibility = View.VISIBLE
    }

    private fun savePosition() {
        val key = currentKey ?: return
        val current = player ?: return
        // 播完后的再次点击从头开始；错误/暂停保留页面会话内的进度，不写书籍正文进度。
        val position = if (current.playbackState == Player.STATE_ENDED) 0L else current.currentPosition
        positions.remove(key)
        positions[key] = position.coerceAtLeast(0L)
        while (positions.size > MAX_SAVED_POSITIONS) positions.remove(positions.keys.first())
    }

    private fun enterFullScreen() {
        val content = root ?: return
        if (dialog != null || !host.isAttachedToWindow) return
        val fullScreen = Dialog(host.context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        fullScreen.requestWindowFeature(Window.FEATURE_NO_TITLE)
        host.removeCallbacks(finishInlineRestore)
        restoringInline = false
        dialog = fullScreen
        gestureBrightness.bind(fullScreen.window)
        (content.parent as? ViewGroup)?.removeView(content)
        fullScreen.setContentView(content, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        fullScreen.setOnDismissListener {
            if (dialog === fullScreen) {
                gestureBrightness.bind(null)
                dialog = null
            }
            if (!releasing && root === content && host.isAttachedToWindow) {
                // 等待恢复窗口的系统栏布局结束，不能把这次尺寸变化误当作换页。
                restoringInline = true
                host.removeCallbacks(finishInlineRestore)
                host.postOnAnimation { host.postOnAnimation(finishInlineRestore) }
                ViewCompat.setOnApplyWindowInsetsListener(content, null)
                content.findViewById<View>(R.id.reader_video_controls).setPadding(0, 0, 0, 0)
                attachInline(content)
                updateFullScreenButton(content)
            }
        }
        fullScreen.window?.let { window ->
            // 只隐藏系统栏不会解除刘海避让，窗口仍会从状态栏下方开始并露出底下的章节标题。
            window.attributes = window.attributes.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            window.setBackgroundDrawableResource(android.R.color.black)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.decorView.setPadding(0, 0, 0, 0)
            ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
                val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars())
                // 视频与黑底铺满窗口；只有操作区避开刘海和临时唤出的系统栏。
                content.findViewById<View>(R.id.reader_video_controls)
                    .setPadding(safe.left, safe.top, safe.right, safe.bottom)
                insets
            }
        }
        fullScreen.show()
        fullScreen.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            WindowCompat.getInsetsController(window, content).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            ViewCompat.requestApplyInsets(content)
        }
        updateFullScreenButton(content)
    }

    /** 返回键先退出 Dialog；正文页也可通过此入口消费自己的返回事件。 */
    fun exitFullScreen(): Boolean {
        val fullScreen = dialog ?: return false
        fullScreen.dismiss()
        return true
    }

    /** 可重复调用；先取消并换代，再拆视图与释放播放器，迟到解析不能重新出声。 */
    fun release() {
        generation++
        loadJob?.cancel()
        loadJob = null
        savePosition()
        lifecycleOwner?.lifecycle?.removeObserver(lifecycleObserver)
        lifecycleOwner = null
        releasing = true
        gestureBrightness.release()
        playerView?.readGestureBrightness = null
        playerView?.writeGestureBrightness = null
        dialog?.dismiss()
        dialog = null
        root?.let { content ->
            content.keepScreenOn = false
            (content.parent as? ViewGroup)?.removeView(content)
        }
        playerView?.resetGestureInteraction()
        playerView?.player = null
        playerView = null
        player?.release()
        player = null
        root = null
        currentKey = null
        currentColumn?.setPlaybackActive(false)
        currentColumn = null
        host.invalidate()
        host.removeCallbacks(finishInlineRestore)
        restoringInline = false
        videoSize = VideoSize.UNKNOWN
        slotBounds.setEmpty()
        inlineBounds.setEmpty()
        if (active?.get() === this) active = null
        releasing = false
    }
}
