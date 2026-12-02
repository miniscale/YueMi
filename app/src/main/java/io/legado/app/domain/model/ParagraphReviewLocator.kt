package io.legado.app.domain.model

import java.security.MessageDigest

/** Stable database keys and the original source action; never placed in an Intent. */
data class ParagraphReviewLocator(
    val bookUrl: String,
    val sourceUrl: String,
    val chapterUrl: String,
    val chapterIndex: Int,
    val paragraphId: String,
    val context: ParagraphReviewContext? = null,
    val legacySrc: String = "",
    val legacyClick: String = "",
) {
    /** Use a fixed operation label; URLs, login state and source scripts must never enter log context. */
    fun diagnosticContext(operation: String): String =
        "operation=$operation sourceHash=${sourceUrl.diagnosticHash()} " +
            "bookHash=${bookUrl.diagnosticHash()} chapterHash=${chapterUrl.diagnosticHash()} " +
            "chapterIndex=$chapterIndex paragraphId=$paragraphId"

    private fun String.diagnosticHash(): String =
        MessageDigest.getInstance("SHA-256").digest(toByteArray(Charsets.UTF_8))
            .take(6).joinToString("") { byte ->
                val value = byte.toInt() and 0xff
                "0123456789abcdef"[value ushr 4].toString() + "0123456789abcdef"[value and 0x0f]
            }
}
