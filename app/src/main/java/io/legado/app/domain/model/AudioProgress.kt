package io.legado.app.domain.model

/** 不可变的进度坐标快照；排队写入的这些值不依赖 Book 的可变字段。 */
data class AudioProgress(
    val bookUrl: String,
    val chapterIndex: Int,
    val position: Int,
    val savedAt: Long,
    val variable: String?,
)

/** 区分 A-B-A 切换、重复播放章节及同章内的进度调整。 */
data class AudioPlaybackKey(val bookUrl: String, val chapterIndex: Int, val generation: Long)

/**
 * 控制播放器进度采样的接纳。已脱离当前选择的播放器仍可保存旧书进度，但不能
 * 覆盖同一本书后续选择或调整进度后的状态。调用方持有此对象的监视器锁，
 * 串行完成选择、快照捕获和入队；锁内不执行 IO 或回调。
 */
class AudioProgressBinding {
    private var generation = 0L
    private var bound: AudioPlaybackKey? = null
    private var obsoleteBound = false

    @Synchronized
    fun bind(key: AudioPlaybackKey) {
        bound = key
        obsoleteBound = !isCurrent(key)
    }

    @Synchronized
    fun boundKey(): AudioPlaybackKey? = bound

    @Synchronized
    fun release(key: AudioPlaybackKey) {
        if (bound == key) bound = null
    }
    var current: AudioPlaybackKey? = null
        private set

    @Synchronized
    fun select(bookUrl: String, chapterIndex: Int): AudioPlaybackKey =
        AudioPlaybackKey(bookUrl, chapterIndex, ++generation).also {
            if (bound?.bookUrl == bookUrl) obsoleteBound = true
            current = it
        }

    @Synchronized
    fun current(bookUrl: String, chapterIndex: Int): AudioPlaybackKey =
        current?.takeIf { it.bookUrl == bookUrl && it.chapterIndex == chapterIndex }
            ?: select(bookUrl, chapterIndex)

    @Synchronized
    fun accepts(key: AudioPlaybackKey): Boolean =
        current == key || (bound == key && !obsoleteBound)

    @Synchronized
    fun isCurrent(key: AudioPlaybackKey): Boolean = current == key

    /** 显式调整进度时更新标识，使后续校验拒绝仍携带调整前标识的采样。 */
    @Synchronized
    fun seek(key: AudioPlaybackKey): AudioPlaybackKey? =
        if (isCurrent(key)) select(key.bookUrl, key.chapterIndex) else null

    /** 携带目标 generation 的停止意图必须匹配播放器实际绑定的媒体。 */
    fun targets(bound: AudioPlaybackKey?, generation: Long?): Boolean =
        generation == null || bound?.generation == generation
}
