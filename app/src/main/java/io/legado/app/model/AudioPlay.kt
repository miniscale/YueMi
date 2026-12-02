package io.legado.app.model

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.constant.IntentAction
import io.legado.app.constant.ReadConstants
import io.legado.app.constant.Status
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.constant.AppConst
import io.legado.app.data.entities.BookSource
import io.legado.app.help.book.CacheManifestHelper
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.getBookSource
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.book.update
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.help.globalExecutor
import io.legado.app.model.webBook.WebBook
import io.legado.app.service.AudioPlayService
import io.legado.app.model.SourceCallBack
import io.legado.app.utils.postEvent
import io.legado.app.utils.startService
import io.legado.app.utils.toastOnUi
import kotlinx.coroutines.CoroutineScope
import io.legado.app.domain.model.AudioProgress
import io.legado.app.domain.model.AudioPlaybackKey
import io.legado.app.domain.model.AudioProgressBinding
import io.legado.app.domain.gateway.AudioProgressGateway
import io.legado.app.data.repository.AudioProgressRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancelChildren
import splitties.init.appCtx
import kotlin.text.trim


@SuppressLint("StaticFieldLeak")
@Suppress("unused")
object AudioPlay : CoroutineScope by MainScope() {
    private const val PROGRESS_SAVE_INTERVAL = 15_000L
    /**
     * 播放模式枚举
     */
    enum class PlayMode(val iconRes: Int) {
        LIST_END_STOP(R.drawable.ic_play_mode_list_end_stop),
        SINGLE_LOOP(R.drawable.ic_play_mode_single_loop),
        RANDOM(R.drawable.ic_play_mode_random),
        LIST_LOOP(R.drawable.ic_play_mode_list_loop);

        fun next(): PlayMode {
            return when (this) {
                LIST_END_STOP -> SINGLE_LOOP
                SINGLE_LOOP -> RANDOM
                RANDOM -> LIST_LOOP
                LIST_LOOP -> LIST_END_STOP
            }
        }
    }

    var playMode = PlayMode.LIST_END_STOP
    var status = Status.STOP
    private var activityContext: Context? = null
    private var serviceContext: Context? = null
    private val context: Context get() = activityContext ?: serviceContext ?: appCtx
    var callback: CallBack? = null
    var book: Book? = null
        set(value) {
            synchronized(progressSaveLock) {
                if (field?.bookUrl != value?.bookUrl) {
                    value?.let { progressSaveLock.select(it.bookUrl, it.durChapterIndex) }
                    lastProgressSaveTime = 0L
                }
                field = value
            }
        }
    var chapterSize = 0
    var simulatedChapterSize = 0
    var durChapterIndex = 0
    var durChapterPos = 0
    var durChapter: BookChapter? = null
    var durPlayUrl = ""
    var durLyric: String? = null
    var durAudioSize = 0
    var inBookshelf = false
    var bookSource: BookSource? = null
    /** URL loads are keyed by book/chapter/generation so stale completions cannot release a new load. */
    val loadingChapters = arrayListOf<AudioPlaybackKey>()
    private var lastProgressSaveTime = 0L
    private val progressSaveLock = AudioProgressBinding()
    private val progressDispatcher by lazy { executor.asCoroutineDispatcher() }
    private val progressGateway: AudioProgressGateway
        get() = AudioProgressRepository(appDb.bookDao)

    /** Player identity is captured together with the original Book for source callbacks. */
    data class PlaybackBinding(val key: AudioPlaybackKey, val book: Book, val source: BookSource?)

    /**
     * A seek refreshes the playback binding, but the admission token remains fixed so completion
     * releases the original loading entry without touching a newer selection's request.
     */
    private class PlayUrlLoad(val loadingKey: AudioPlaybackKey, var binding: PlaybackBinding) {
        var finished = false
    }
    private var pendingPlayUrlLoad: PlayUrlLoad? = null

    fun playbackBinding(): PlaybackBinding? = synchronized(progressSaveLock) {
        val book = book ?: return null
        PlaybackBinding(progressSaveLock.current(book.bookUrl, durChapterIndex), book, bookSource)
    }

    fun bindPlayer(binding: PlaybackBinding) = progressSaveLock.bind(binding.key)
    fun releasePlayer(binding: PlaybackBinding) = progressSaveLock.release(binding.key)
    fun isCurrent(binding: PlaybackBinding) = progressSaveLock.isCurrent(binding.key)
    fun targetsPlayer(binding: PlaybackBinding?, generation: Long?) =
        progressSaveLock.targets(binding?.key, generation)

    /** No reads of global coordinates occur after this admission check. */
    fun playerProgress(binding: PlaybackBinding, position: Int, force: Boolean): Boolean =
        synchronized(progressSaveLock) {
            if (position < 0 || !progressSaveLock.accepts(binding.key)) return false
            if (!force && !isCurrent(binding)) return false
            if (isCurrent(binding)) durChapterPos = position
            val now = System.currentTimeMillis()
            if (force || now - lastProgressSaveTime >= PROGRESS_SAVE_INTERVAL) {
                if (isCurrent(binding)) lastProgressSaveTime = now
                submitProgressSave(binding.book, binding.key, position, binding.source, false)
            }
            true
        }

    private fun invalidatePlayer(): AudioPlaybackKey? = synchronized(progressSaveLock) {
        book?.let { currentBook ->
            progressSaveLock.select(currentBook.bookUrl, durChapterIndex)
        }
    }

    /** Scalar coordinates are fixed before submission, independently of mutable playback state. */
    private data class ProgressSave(
        val book: Book,
        val bookUrl: String,
        val key: AudioPlaybackKey,
        val chapterIndex: Int,
        val position: Int,
        val time: Long,
        val variable: String?,
        val source: BookSource?,
        val notifyChapter: Boolean,
        val displayBook: Book,
    )
    val executor = globalExecutor

    /**
     * 切换播放模式
     */
    fun changePlayMode() {
        synchronized(progressSaveLock) {
            playMode = playMode.next()
            book?.let {
                it.setPlayMode(playMode.ordinal)
                submitReadConfigSave(it)
            }
        }
        postEvent(EventBus.PLAY_MODE_CHANGED, playMode)
    }

    /**
     * 更新数据
     * @param book 书籍
     */
    fun upData(book: Book) {
        AudioPlay.book = book
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        if (durChapterIndex != book.durChapterIndex) {
            stopPlay()
            synchronized(progressSaveLock) {
                progressSaveLock.select(book.bookUrl, book.durChapterIndex)
                durChapterIndex = book.durChapterIndex
                durChapterPos = book.durChapterPos
            }
            durPlayUrl = ""
            durLyric = null
            durAudioSize = 0
        }
        upDurChapter()
    }

    /**
     * 重置数据
     * @param book 书籍
     */
    fun resetData(book: Book) {
        stop()
        synchronized(progressSaveLock) {
            AudioPlay.book = book
            progressSaveLock.select(book.bookUrl, book.durChapterIndex)
            durChapterIndex = book.durChapterIndex
            durChapterPos = book.durChapterPos
            lastProgressSaveTime = 0L
        }
        chapterSize = appDb.bookChapterDao.getChapterCount(book.bookUrl)
        simulatedChapterSize = if (book.readSimulating()) {
            book.simulatedTotalChapterNum()
        } else {
            chapterSize
        }
        bookSource = book.getBookSource()
        PlayMode.entries.getOrNull(book.getPlayMode())?.let{
            playMode = it
            postEvent(EventBus.PLAY_MODE_CHANGED, it)
        }
        val playSpeed = book.getPlaySpeed()
        AudioPlayService.playSpeed = playSpeed
        postEvent(EventBus.AUDIO_SPEED, playSpeed)
        durPlayUrl = ""
        durLyric = null
        durAudioSize = 0
        upDurChapter()
        SourceCallBack.callBackBook(SourceCallBack.START_READ, bookSource, book, durChapter)
        postEvent(EventBus.AUDIO_BUFFER_PROGRESS, 0)
    }

    /**
     * 阅读暂停/停止：以当前章节名收口并落库当前会话
     */
    fun flushReadTime() {
        if (!AppConfig.enableReadRecord) {
            return
        }
        val book = book ?: return
        ReadSessionRecorder.onReadTick(
            deviceId = AppConst.androidId,
            bookName = book.name,
            bookAuthor = book.author,
            chapterTitle = book.durChapterTitle.orEmpty()
        )
        ReadSessionRecorder.flush()
    }

    fun markReadStart() {
        if (!AppConfig.enableReadRecord) {
            return
        }
        val book = book ?: return
        ReadSessionRecorder.onReadStart(
            deviceId = AppConst.androidId,
            bookName = book.name,
            bookAuthor = book.author,
            chapterTitle = book.durChapterTitle.orEmpty()
        )
    }

    /**
     * 添加当前播放选择的加载项
     * @param key 包含书籍、章节和选择代次的请求键
     * @return 是否添加成功
     */
    private fun addLoading(key: AudioPlaybackKey): Boolean {
        synchronized(this) {
            if (loadingChapters.contains(key)) return false
            loadingChapters.add(key)
            return true
        }
    }

    /**
     * 移除指定播放选择的加载项；旧请求完成时不能释放新 generation 的同章请求。
     */
    private fun removeLoading(key: AudioPlaybackKey) {
        synchronized(this) {
            loadingChapters.remove(key)
        }
    }

    /**
     * 加载或更新播放URL
     */
    fun loadOrUpPlayUrl() {
        if (durPlayUrl.isEmpty()) {
            loadPlayUrl()
        } else {
            upPlayUrl()
        }
    }

    /**
     * 加载播放URL
     */
    private fun loadPlayUrl() {
        val load = synchronized(progressSaveLock) {
            val binding = playbackBinding() ?: return
            // A same-selection seek rebinds the in-flight load; do not issue a duplicate fetch.
            if (pendingPlayUrlLoad?.binding?.key == binding.key) return
            if (!addLoading(binding.key)) return
            PlayUrlLoad(binding.key, binding).also { pendingPlayUrlLoad = it }
        }
        val binding = load.binding
        val index = binding.key.chapterIndex
        val book = binding.book
        val bookSource = binding.source
        if (bookSource != null) {
            upDurChapter()
            val chapter = durChapter
            if (chapter == null) {
                finishPlayUrlLoad(load)
                return
            }
            if (chapter.isVolume) {
                skipTo(index + 1)
                finishPlayUrlLoad(load)
                return
            }
            // 已离线缓存的章节直接播本地缓存，不再解析链接（断网也能播，且链接可能已过期）；
            // 缓存按缓存当时的地址做 key，所以这里取"确实有缓存的地址"，与视频播放链路口径一致；
            // 清单功能之前边播边缓存留下的老缓存没有留地址，只有一章有时按缓存内容反推一次
            val cachedUrl = CacheManifestHelper.cachedMediaUrl(book, chapter)
                ?: CacheManifestHelper.recoverLegacyMediaUrl(book)
            if (cachedUrl != null) {
                if (isCurrent(load.binding) && chapter.index == durChapterIndex) {
                    durPlayUrl = cachedUrl
                    durLyric = chapter.getVariable("lyric")
                    callback?.upLyric(durLyric)
                    upPlayUrl()
                }
                finishPlayUrlLoad(load)
                return
            }
            upLoading(true)
            WebBook.getContent(this, bookSource, book, chapter)
                .onSuccess { content ->
                    val content = content.trim()
                    if (content.isEmpty()) {
                        if (isCurrent(load.binding)) appCtx.toastOnUi("未获取到资源链接")
                    } else {
                        if (isCurrent(load.binding)) contentLoadFinish(chapter, content)
                    }
                }.onError {
                    val current = isCurrent(load.binding)
                    AppLog.put("获取资源链接出错\n$it", it, current)
                    if (current) upLoading(false)
                }.onCancel {
                    finishPlayUrlLoad(load)
                }.onFinally {
                    if (isCurrent(load.binding)) callback?.upLyric(durLyric)
                    finishPlayUrlLoad(load)
                }
        } else {
            finishPlayUrlLoad(load)
            appCtx.toastOnUi("book or source is null")
        }
    }

    private fun finishPlayUrlLoad(load: PlayUrlLoad) {
        synchronized(progressSaveLock) {
            if (load.finished) return
            load.finished = true
            if (pendingPlayUrlLoad === load) pendingPlayUrlLoad = null
            removeLoading(load.loadingKey)
        }
    }

    /**
     * 加载完成
     */
    private fun contentLoadFinish(chapter: BookChapter, content: String) {
        if (chapter.index == book?.durChapterIndex) {
            durPlayUrl = content
            durLyric = chapter.getVariable("lyric")
            upPlayUrl()
        }
    }

    /**
     * 更新播放URL
     */
    private fun upPlayUrl() {
        if (isPlayToEnd()) {
            playNew()
        } else {
            play()
        }
    }

    /**
     * 播放当前章节
     */
    fun play() {
        context.startService<AudioPlayService> {
            action = IntentAction.play
        }
    }

    /**
     * 从头播放新章节
     */
    private fun playNew() {
        context.startService<AudioPlayService> {
            action = IntentAction.playNew
        }
    }

    /**
     * 更新当前章节
     */
    fun upDurChapter() {
        val book = book ?: return
        durChapter = appDb.bookChapterDao.getChapter(book.bookUrl, durChapterIndex)
        //章节 end 存的是上次播放实测到的时长；历史数据里可能混进过 TIME_UNSET，别拿它当进度条 max
        durAudioSize = durChapter?.end?.takeIf { it > 0 }?.toInt() ?: 0
        val title = durChapter?.title ?: appCtx.getString(R.string.data_loading)
        postEvent(EventBus.AUDIO_SUB_TITLE, title)
        postEvent(EventBus.AUDIO_SIZE, durAudioSize)
        postEvent(EventBus.AUDIO_PROGRESS, durChapterPos)
    }

    /**
     * 暂停播放
     * @param context 上下文
     */
    fun pause(context: Context) {
        if (AudioPlayService.isRun) {
            context.startService<AudioPlayService> {
                action = IntentAction.pause
            }
        }
    }

    /**
     * 恢复播放
     * @param context 上下文
     */
    fun resume(context: Context) {
        if (AudioPlayService.isRun) {
            context.startService<AudioPlayService> {
                action = IntentAction.resume
            }
        }
    }

    /**
     * 停止播放
     */
    fun stop() {
        val generation = progressSaveLock.boundKey()?.generation
        if (AudioPlayService.isRun) {
            context.startService<AudioPlayService> {
                action = IntentAction.stop
                generation?.let { putExtra("audioGeneration", it) }
            }
        }
    }

    /**
     * 设置播放速度
     * @param speed 播放速度
     */
    fun setSpeed(speed: Float) {
        if (AudioPlayService.isRun) {
            val clampedSpeed = speed.coerceIn(ReadConstants.MIN_PLAY_SPEED, ReadConstants.MAX_PLAY_SPEED)
            synchronized(progressSaveLock) {
                book?.let {
                    it.setPlaySpeed(clampedSpeed)
                    submitReadConfigSave(it)
                }
            }
            context.startService<AudioPlayService> {
                action = IntentAction.setSpeed
                putExtra("speed", clampedSpeed)
            }
        }
    }

    /**
     * 调整播放进度
     * @param position 播放位置
     */
    fun adjustProgress(position: Int) {
        val binding = synchronized(progressSaveLock) {
            val pendingLoad = pendingPlayUrlLoad?.takeIf { it.binding.key == playbackBinding()?.key }
            invalidatePlayer()
            durChapterPos = position.coerceAtLeast(0)
            saveRead()
            playbackBinding().also { selected ->
                // Seeking changes the offset, not the resource being resolved for this selection.
                if (selected != null) pendingLoad?.binding = selected
            }
        }
        if (AudioPlayService.isRun) {
            context.startService<AudioPlayService> {
                action = IntentAction.adjustProgress
                putExtra("position", position)
                binding?.let { putExtra("audioGeneration", it.key.generation) }
            }
        }
    }

    /**
     * 跳转到指定章节
     * @param index 章节索引
     */
    fun skipTo(index: Int) {
        Coroutine.async {
            stopPlay()
            if (index in 0..<simulatedChapterSize) {
                synchronized(progressSaveLock) {
                    durChapterIndex = index
                    durChapterPos = 0
                    invalidatePlayer()
                }
                durPlayUrl = ""
                durLyric = null
                saveRead()
                loadPlayUrl()
            }
        }
    }

    /**
     * 播放上一章
     */
    fun prev() {
        Coroutine.async {
            stopPlay()
            if (durChapterIndex > 0) {
                synchronized(progressSaveLock) {
                    durChapterIndex -= 1
                    durChapterPos = 0
                    invalidatePlayer()
                }
                durPlayUrl = ""
                durLyric = null
                saveRead()
                loadPlayUrl()
            }
        }
    }

    /**
     * 播放下一章
     */
    fun next() {
        stopPlay()
        flushReadTime()
        when (playMode) {
            PlayMode.LIST_END_STOP -> {
                if (durChapterIndex + 1 < simulatedChapterSize) {
                    synchronized(progressSaveLock) {
                        durChapterIndex += 1
                        durChapterPos = 0
                        invalidatePlayer()
                    }
                    durPlayUrl = ""
                    durLyric = null
                    saveRead()
                    loadPlayUrl()
                }
            }

            PlayMode.SINGLE_LOOP -> {
                synchronized(progressSaveLock) {
                    durChapterPos = 0
                    invalidatePlayer()
                }
                durPlayUrl = ""
                durLyric = null
                saveRead()
                loadPlayUrl()
            }

            PlayMode.RANDOM -> {
                synchronized(progressSaveLock) {
                    durChapterIndex = (0 until simulatedChapterSize).random()
                    durChapterPos = 0
                    invalidatePlayer()
                }
                durPlayUrl = ""
                durLyric = null
                saveRead()
                loadPlayUrl()
            }

            PlayMode.LIST_LOOP -> {
                synchronized(progressSaveLock) {
                    durChapterIndex = (durChapterIndex + 1) % simulatedChapterSize
                    durChapterPos = 0
                    invalidatePlayer()
                }
                durPlayUrl = ""
                durLyric = null
                saveRead()
                loadPlayUrl()
            }
        }
    }

    /**
     * 设置定时器
     * @param minute 分钟数
     */
    fun setTimer(minute: Int) {
        if (AudioPlayService.isRun) {
            val intent = Intent(context, AudioPlayService::class.java)
            intent.action = IntentAction.setTimer
            intent.putExtra("minute", minute)
            context.startService(intent)
        } else {
            AudioPlayService.timeMinute = minute
            postEvent(EventBus.AUDIO_DS, minute)
        }
    }

    /**
     * 增加定时器时间
     */
    fun addTimer() {
        val intent = Intent(context, AudioPlayService::class.java)
        intent.action = IntentAction.addTimer
        context.startService(intent)
    }

    /**
     * 停止播放
     */
    fun stopPlay() {
        val generation = progressSaveLock.boundKey()?.generation
        if (AudioPlayService.isRun) {
            context.startService<AudioPlayService> {
                action = IntentAction.stopPlay
                generation?.let { putExtra("audioGeneration", it) }
            }
        }
    }

    /**
     * 保存阅读进度
     * @param first 是否首次保存
     */
    fun saveRead(first: Boolean = false) {
        synchronized(progressSaveLock) {
            val book = book ?: return
            val key = progressSaveLock.current(book.bookUrl, durChapterIndex)
            submitProgressSave(book, key, durChapterPos, bookSource, first)
        }
    }

    /** Caller holds progressSaveLock; settings use the same FIFO as coordinate writes. */
    private fun submitReadConfigSave(book: Book) {
        val bookUrl = book.bookUrl
        val readConfig = Book.Converters().readConfigToString(book.readConfig)
        Coroutine.async(context = progressDispatcher, executeContext = progressDispatcher,
            start = CoroutineStart.LAZY) {
            try {
                progressGateway.saveReadConfig(bookUrl, readConfig)
            } catch (e: Exception) {
                AppLog.put("保存音频配置失败", e, true)
            }
        }.apply { start() }
    }

    /** Caller holds progressSaveLock, making snapshot capture and FIFO submission one operation. */
    private fun submitProgressSave(
        book: Book,
        key: AudioPlaybackKey,
        position: Int,
        source: BookSource?,
        first: Boolean,
    ) {
        val chapterIndex = key.chapterIndex
        val time = System.currentTimeMillis()
        val save = ProgressSave(book, key.bookUrl, key, chapterIndex, position, time, book.variable, source,
            first || book.durChapterIndex != chapterIndex,
            book.copy(durChapterIndex = chapterIndex, durChapterPos = position,
                durChapterTime = time, lastCheckCount = 0))
        // Existing play/resume callers read progress from the in-memory Book as well as globals.
        book.lastCheckCount = 0
        book.durChapterTime = time
        book.durChapterIndex = chapterIndex
        book.durChapterPos = position
        Coroutine.async(context = progressDispatcher, executeContext = progressDispatcher,
            start = CoroutineStart.LAZY) {
            try {
                progressGateway.save(AudioProgress(save.bookUrl, save.chapterIndex, save.position, save.time, save.variable))
                if (save.notifyChapter) prepareSavedChapter(save)
            } catch (e: Exception) {
                AppLog.put("保存音频进度失败", e, true)
            }
        }.apply { start() }
    }

    /** Rule evaluation and source scripts must not block the shared serial DB writer. */
    private fun prepareSavedChapter(save: ProgressSave) {
        Coroutine.async(start = CoroutineStart.LAZY) {
            val chapter = appDb.bookChapterDao.getChapter(save.bookUrl, save.chapterIndex)
                ?: return@async
            val title = chapter.getDisplayTitle(
                ContentProcessor.get(save.displayBook.name, save.displayBook.origin).getTitleReplaceRules(),
                save.displayBook.getUseReplaceRule(),
                replaceBook = save.displayBook.toReplaceBook()
            )
            synchronized(progressSaveLock) {
                if (progressSaveLock.accepts(save.key) && save.book.durChapterIndex == save.chapterIndex) {
                    save.book.durChapterTitle = title
                }
                Coroutine.async(context = progressDispatcher, executeContext = progressDispatcher,
                    start = CoroutineStart.LAZY) {
                    try {
                        if (progressSaveLock.accepts(save.key)) {
                            progressGateway.saveTitle(save.bookUrl, save.chapterIndex, title)
                        }
                    } catch (e: Exception) {
                        AppLog.put("保存音频章节标题失败", e, true)
                    }
                }.apply { start() }
            }
            // Retain the original Book reference so callback variable mutations remain visible.
            SourceCallBack.callBackBook(SourceCallBack.SAVE_READ, save.source, save.book,
                chapter, save.time.toString())
        }.onError {
            AppLog.put("准备音频章节信息失败", it, true)
        }.apply { start() }
    }

    /**
     * 保存章节长度
     */
    fun saveDurChapter(audioSize: Long) {
        val chapter = durChapter ?: return
        Coroutine.async {
            durAudioSize = audioSize.toInt()
            chapter.end = audioSize
            chapter.update()
        }
    }

    /**
     * 播放位置变化
     * @param position 播放位置
     */
    fun playPositionChanged(position: Int) {
        playbackBinding()?.let { playerProgress(it, position, force = false) }
    }

    /**
     * 更新加载状态
     * @param loading 是否正在加载
     */
    fun upLoading(loading: Boolean) {
        callback?.upLoading(loading)
    }

    /**
     * 判断是否播放到结尾
     * @return 是否播放到结尾
     */
    private fun isPlayToEnd(): Boolean {
        return durChapterIndex + 1 == simulatedChapterSize
                && durChapterPos == durAudioSize
    }

    /**
     * 注册回调
     * @param context 上下文
     */
    fun register(context: Context) {
        activityContext = context
        callback = context as CallBack
    }

    /**
     * 取消注册回调
     * @param context 上下文
     */
    fun unregister(context: Context) {
        if (activityContext === context) {
            activityContext = null
            callback = null
        }
        coroutineContext.cancelChildren()
    }

    /**
     * 注册服务回调
     * @param context 上下文
     */
    fun registerService(context: Context) {
        serviceContext = context
    }

    /**
     * 取消注册服务回调
     */
    fun unregisterService() {
        serviceContext = null
    }

    interface CallBack {

        fun upLoading(loading: Boolean)
        fun upLyric(lyric: String?)
        fun upLyricP(position: Int)
    }

}
