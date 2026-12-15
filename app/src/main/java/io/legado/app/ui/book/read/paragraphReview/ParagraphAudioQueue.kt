package io.legado.app.ui.book.read.paragraphReview

/**
 * 当前段评列表中可连续播放的一条配音。
 *
 * [id] 保留评论身份便于调用方对齐条目，[url] 保持与 `toggle(url)`、失败提示和播放器状态完全一致；
 * 队列按 [url] 判重和定位，不按评论 id，因为不同评论可能引用同一段音频。
 */
internal data class ParagraphAudioTrack(
    val id: String,
    val url: String,
)

/**
 * 按当前界面真实可见的顺序提取已加载配音，不发起评论加载或预取。
 *
 * 复用列表投影：折叠时只含内嵌预览回复，展开时才包含独立加载的回复；无 `audioUrl`、空白地址、
 * 被回复去重隐藏的条目不会进入队列。屏蔽/筛选后的隐藏项已由 `ReviewBlockRules.project` 从传入的
 * `state` 中排除，调用方应传入当前展示的可见状态。同一非空 URL 只保留首次出现，避免结束后绕回自身。
 */
internal fun paragraphAudioTracks(state: ParagraphReviewUiState): List<ParagraphAudioTrack> {
    val seenUrls = HashSet<String>()
    return paragraphReviewListEntries(state).mapNotNull { entry ->
        val item = when (entry) {
            is ParagraphReviewListEntry.Root -> entry.item
            is ParagraphReviewListEntry.Reply -> entry.item
            else -> return@mapNotNull null
        }
        val url = item.audioUrl?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (!seenUrls.add(url)) return@mapNotNull null
        ParagraphAudioTrack(id = item.id, url = url)
    }
}

/**
 * 纯决策：仅当连续播放开启、当前 URL 仍在队列中且后一项未失败时返回下一项。
 *
 * 不按环查找、不跳过失败项、不在当前项消失时退回首项；失败项只能由用户手动点击重新开始。
 */
internal fun nextParagraphAudioTrack(
    tracks: List<ParagraphAudioTrack>,
    currentUrl: String?,
    failedUrls: Set<String> = emptySet(),
    continuous: Boolean = true,
): ParagraphAudioTrack? {
    if (!continuous || currentUrl.isNullOrBlank()) return null
    val currentIndex = tracks.indexOfFirst { it.url == currentUrl }
    if (currentIndex < 0) return null
    val next = tracks.getOrNull(currentIndex + 1) ?: return null
    return next.takeUnless { it.url in failedUrls }
}

/**
 * 段评配音的纯 JVM 队列状态机，不持有播放器、上下文或协程。
 *
 * 每次手动/自动开始都会产生新的令牌，`STATE_ENDED` 只允许消费当前令牌一次：
 * 重复事件、旧播放器迟到的回调、关闭连续播放后再开启，都不能让已消费的结束事件再次续播。
 * 播放失败只终止当前令牌并记住失败 URL：不自动跳到后一项，也不越过它重试；
 * 用户手动点击该 URL 后才清除失败标记。队列更新只影响下一次结束时的选择，不主动触发播放。
 */
internal class ParagraphAudioQueue {
    private var currentTracks: List<ParagraphAudioTrack> = emptyList()
    private var currentToken = 0L
    private var nextToken = 1L
    private var active: String? = null
    private val failedUrls = HashSet<String>()

    val tracks: List<ParagraphAudioTrack>
        get() = currentTracks

    val activeUrl: String?
        get() = active

    /** 保存新页面快照；去除空白地址与重复 URL（首次出现优先），并清理已不在队列中的失败记录。 */
    fun updateQueue(tracks: List<ParagraphAudioTrack>) {
        val normalized = ArrayList<ParagraphAudioTrack>(tracks.size)
        val urls = HashSet<String>(tracks.size)
        for (track in tracks) {
            if (track.url.isNotBlank() && urls.add(track.url)) normalized.add(track)
        }
        currentTracks = normalized
        failedUrls.retainAll(urls)
    }

    /** 用户点击：清除该 URL 的历史失败标记，允许再次播放并在结束后继续。 */
    fun onManualStart(url: String): Long {
        failedUrls.remove(url)
        return begin(url)
    }

    /** 自动续播：不触碰失败记录，令牌仍会替换旧播放，防止旧结束事件污染新曲目。 */
    fun onAutomaticStart(url: String): Long = begin(url)

    private fun begin(url: String): Long {
        currentToken = nextToken++
        active = url
        return currentToken
    }

    /**
     * 处理当前播放唯一一次结束事件；无论是否开启连续播放都会消费令牌。
     * 返回下一项的 URL，由调用方实际启动播放，本类不自行预取或调度。
     */
    fun onEnded(token: Long, continuous: Boolean): String? {
        if (token == 0L || token != currentToken) return null
        currentToken = 0L
        return nextParagraphAudioTrack(currentTracks, active, failedUrls, continuous)?.url
    }

    /** 仅当前播放失败才生效；旧令牌的迟到错误不得污染已切换的曲目。 */
    fun onFailure(token: Long, url: String) {
        if (token == 0L || token != currentToken) return
        currentToken = 0L
        if (url.isNotBlank()) failedUrls.add(url)
    }

    /** 释放/切段时清空队列、活动曲目和失败记录；令牌保持单调，避免旧回调命中新会话。 */
    fun reset() {
        currentTracks = emptyList()
        currentToken = 0L
        active = null
        failedUrls.clear()
    }
}

/**
 * 段评面板与播放器之间的轻量桥接：只接受界面实际展示的可见状态（已应用屏蔽与本地筛选）。
 *
 * 可见列表变化时立即重算队列；宿主停止时播放器 `release` 会清空内部队列，但这里保留最后一份
 * 可见配音快照，在下一次 START 或主动停止后重填，不保留已隐藏的旧曲目，也不会触发播放。
 */
internal class ParagraphAudioQueueFeed(
    private val applyTracks: (List<ParagraphAudioTrack>) -> Unit,
) {
    private var latestTracks: List<ParagraphAudioTrack> = emptyList()

    fun show(state: ParagraphReviewUiState) {
        val tracks = paragraphAudioTracks(state)
        latestTracks = tracks
        applyTracks(tracks)
    }

    fun resume() {
        applyTracks(latestTracks)
    }
}
