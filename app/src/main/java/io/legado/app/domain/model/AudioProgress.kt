package io.legado.app.domain.model

/** Immutable coordinates; queued writes never retain mutable Book fields. */
data class AudioProgress(
    val bookUrl: String,
    val chapterIndex: Int,
    val position: Int,
    val savedAt: Long,
    val variable: String?,
)

/** Distinguishes A-B-A, repeated chapters and seeks within the same chapter. */
data class AudioPlaybackKey(val bookUrl: String, val chapterIndex: Int, val generation: Long)

/**
 * Admission for player samples. A detached player may finish its old book, but cannot
 * overwrite a later selection/seek of that same book. Callers serialize selection,
 * capture and enqueue under this monitor; no IO or callbacks run under it.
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

    /** Explicit seek rotates the token, rejecting already queued pre-seek samples. */
    @Synchronized
    fun seek(key: AudioPlaybackKey): AudioPlaybackKey? =
        if (isCurrent(key)) select(key.bookUrl, key.chapterIndex) else null

    /** Targeted stop intents must match the media actually bound to the player. */
    fun targets(bound: AudioPlaybackKey?, generation: Long?): Boolean =
        generation == null || bound?.generation == generation
}
