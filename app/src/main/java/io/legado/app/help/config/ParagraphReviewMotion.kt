package io.legado.app.help.config

/** 原生段评的面板和遮罩共用一次过渡。偏好存毫秒，避免调整档位顺序改变已有设置。 */
internal object ParagraphReviewMotion {
    private const val OPEN_MS = 300L
    const val DEFAULT_CLOSE_MS = 150
    val closeOptionsMs = listOf(0, DEFAULT_CLOSE_MS, 300, 450)

    fun normalizeCloseMs(value: Int): Int =
        if (value in closeOptionsMs) value else DEFAULT_CLOSE_MS

    fun durationMs(opening: Boolean, animationsEnabled: Boolean, closeMs: Int): Long = when {
        !animationsEnabled -> 0L
        opening -> OPEN_MS
        else -> normalizeCloseMs(closeMs).toLong()
    }
}
