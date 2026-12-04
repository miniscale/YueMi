package io.legado.app.model

import okio.ByteString.Companion.decodeBase64
import java.net.URLDecoder

/**
 * 阅读页图片预览共用的纯数据分类与解码规则，不求值图片选项或点击脚本。
 *
 * 生成图和 SVG 需要独立栅格快照；普通图片可继续使用原文件以保留动图帧。
 */
internal object ReaderImagePreviewSource {
    private val optionsStart = Regex(",\\s*(?=\\{)")

    /** 去除逗号后接 JSON 对象的选项尾缀，保留供解码器使用的图片部分。 */
    fun imagePart(raw: String): String = optionsStart.find(raw)?.let {
        raw.substring(0, it.range.first)
    } ?: raw

    fun needsSnapshot(raw: String): Boolean = raw.startsWith("bubble://paragraph") ||
        raw.startsWith("dp:", true) || raw.startsWith("native://review,") ||
        raw.startsWith("data:image/svg+xml", true)

    /** 对已读取的文件前缀做保守 SVG 识别；允许 BOM/XML 声明，不作为完整 XML 校验。 */
    fun isSvgPrefix(prefix: String): Boolean =
        prefix.trimStart('\uFEFF', ' ', '\t', '\r', '\n').let {
            (it.startsWith("<svg", true) || it.startsWith("<?xml", true) ||
                it.startsWith("<!DOCTYPE", true)) &&
                Regex("<svg(?:\\s|/?>)", RegexOption.IGNORE_CASE).containsMatchIn(it)
        }

    /** 将完整 SVG 等比缩入宽 1080、高 32768、总像素 8388608 的预算，不放大原图。 */
    fun rasterSize(width: Float, height: Float): Pair<Int, Int>? {
        if (!width.isFinite() || !height.isFinite() || width <= 0 || height <= 0) return null
        val w = width.toDouble()
        val h = height.toDouble()
        val scale = minOf(1.0, 1080.0 / w, 32768.0 / h, kotlin.math.sqrt(8_388_608.0 / (w * h)))
        return (w * scale).toInt().coerceAtLeast(1) to (h * scale).toInt().coerceAtLeast(1)
    }

    /** 只解码有界 SVG data URI；非 Base64 载荷先保护加号，避免 URLDecoder 将其误当空格。 */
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
