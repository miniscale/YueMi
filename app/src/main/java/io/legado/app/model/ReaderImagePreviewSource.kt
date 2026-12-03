package io.legado.app.model

import okio.ByteString.Companion.decodeBase64
import java.net.URLDecoder

/** Inert source classification/decoding shared by the reader preview adapter and its tests. */
internal object ReaderImagePreviewSource {
    private val optionsStart = Regex(",\\s*(?=\\{)")

    fun imagePart(raw: String): String = optionsStart.find(raw)?.let {
        raw.substring(0, it.range.first)
    } ?: raw

    fun needsSnapshot(raw: String): Boolean = raw.startsWith("bubble://paragraph") ||
        raw.startsWith("dp:", true) || raw.startsWith("native://review,") ||
        raw.startsWith("data:image/svg+xml", true)

    fun isSvgPrefix(prefix: String): Boolean =
        prefix.trimStart('\uFEFF', ' ', '\t', '\r', '\n').let {
            (it.startsWith("<svg", true) || it.startsWith("<?xml", true) ||
                it.startsWith("<!DOCTYPE", true)) &&
                Regex("<svg(?:\\s|/?>)", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }

    /** Scales the complete SVG into the decoder budget, preserving aspect ratio without clipping. */
    fun rasterSize(width: Float, height: Float): Pair<Int, Int>? {
        if (!width.isFinite() || !height.isFinite() || width <= 0 || height <= 0) return null
        val w = width.toDouble()
        val h = height.toDouble()
        val scale = minOf(1.0, 1080.0 / w, 32768.0 / h, kotlin.math.sqrt(8_388_608.0 / (w * h)))
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    fun svgText(raw: String): String? = runCatching {
        require(raw.length <= 2_097_152)
        val image = imagePart(raw)
        val header = image.substringBefore(',')
        require(header.substringBefore(';').equals("data:image/svg+xml", true))
        require(image.contains(','))
        val payload = image.substringAfter(',')
        if (header.endsWith(";base64", true)) payload.decodeBase64()?.utf8()
        else URLDecoder.decode(payload.replace("+", "%2B"), "UTF-8")
    }.getOrNull()
}
