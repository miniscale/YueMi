package io.legado.app.model

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Size
import io.legado.app.help.config.AppConfig
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.utils.SvgUtils
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

/**
 * 段评气泡渲染器。
 *
 * 将 bubble://paragraph 协议的图片请求转换为 SVG 气泡位图。
 * 根据 [BubblePackageManager] 的当前配置渲染气泡，支持颜色区分（常规/强调）
 * 和数字、配音等角标显示。
 *
 * URL 格式：bubble://paragraph?num=12&status=emphasis
 * - num: 气泡内显示的数字
 * - status: normal（常规色）或 emphasis（强调色）
 * - displayText: 可选，覆盖显示文本
 * - displayColor: 可选，覆盖显示颜色
 * - badgeText / badge: 可选，右上角角标；badgeColor 缺省跟随气泡颜色
 */
object ParagraphBubbleRenderer {

    /** URL 协议前缀 */
    const val SCHEME_PREFIX = "bubble://paragraph"

    /** 判断 URL 是否为气泡请求 */
    fun isBubbleSrc(src: String): Boolean {
        return src.startsWith(SCHEME_PREFIX)
    }

    /** 根据缩放比例计算气泡渲染尺寸 */
    fun getSize(src: String): Size {
        val scale = BubblePackageManager.currentEntry().config.sizeScale
            .coerceIn(BubblePackageManager.MIN_SIZE_SCALE, BubblePackageManager.MAX_SIZE_SCALE)
        val side = (64f * scale).roundToInt().coerceAtLeast(1)
        return Size(side, side)
    }

    /** 以当前字号为一字宽，避免叠加旧段评占位字符的额外放大。 */
    fun inlineWidth(
        textSize: Float,
        sizeScale: Float = BubblePackageManager.currentEntry().config.sizeScale,
    ): Float {
        val scale = sizeScale
            .coerceIn(BubblePackageManager.MIN_SIZE_SCALE, BubblePackageManager.MAX_SIZE_SCALE)
        return textSize * scale
    }

    /** 生成缓存 key，包含配置版本、缩放、模式、颜色等信息 */
    fun cacheKey(src: String, width: Int, height: Int?): String {
        val config = BubblePackageManager.currentEntry().config
        val color = resolveColor(config, status(src), displayColor(src))
        return buildString {
            append("paragraph-bubble/7#")
            append(src)
            append("#")
            append(width)
            append("x")
            append(height ?: 0)
            append("#")
            append(BubblePackageManager.activeDirName())
            append("#")
            append(config.updatedAt)
            append("#")
            append(config.sizeScale)
            append("#")
            append(if (AppConfig.isNightTheme) "night" else "day")
            append("#")
            append(color)
        }
    }

    /**
     * 渲染气泡位图。
     * 从 URL 解析数字和状态，替换 SVG 模板占位符后生成位图。
     */
    fun render(src: String, width: Int, height: Int?): Bitmap? {
        val config = BubblePackageManager.currentEntry().config
        val color = resolveColor(config, status(src), displayColor(src))
        val text = displayText(src)
        return renderBitmap(
            config.svgTemplate,
            text,
            color,
            badgeText(src),
            normalizeColor(queryValueOrNull(src, "badgeColor"), color),
            ParagraphBubbleTemplate.badgeType(
                listOf("badgeType", "type", "badgeText", "badge").mapNotNull { key ->
                    queryValueOrNull(src, key)?.let { key to it }
                }.toMap()
            ),
            audioBadgeSvgTemplate = config.audioBadgeSvgTemplate,
            width = width,
            height = height,
        )
    }

    /** Exports the same active template, colors and badge composition without rasterizing it. */
    fun renderSvg(src: String): String {
        val config = BubblePackageManager.currentEntry().config
        val color = resolveColor(config, status(src), displayColor(src))
        return ParagraphBubbleTemplate.render(
            config.svgTemplate, displayText(src), color, badgeText(src),
            normalizeColor(queryValueOrNull(src, "badgeColor"), color),
            ParagraphBubbleTemplate.badgeType(
                listOf("badgeType", "type", "badgeText", "badge").mapNotNull { key ->
                    queryValueOrNull(src, key)?.let { key to it }
                }.toMap()
            ), config.audioBadgeSvgTemplate,
        )
    }

    /** 渲染模板；导入或手动修改的配音模板无法被平台解析时，重试默认角标。 */
    fun renderBitmap(
        template: String,
        text: String,
        color: String,
        badgeText: String = "",
        badgeColor: String = color,
        badgeType: Int = 0,
        audioBadgeSvgTemplate: String? = null,
        width: Int,
        height: Int?,
    ): Bitmap? {
        fun decode(audioTemplate: String?): Bitmap? {
            val svg = ParagraphBubbleTemplate.render(
                template, text, color, badgeText, badgeColor, badgeType, audioTemplate,
            )
            return SvgUtils.createBitmap(
                ByteArrayInputStream(svg.toByteArray()), width.coerceAtLeast(1), height,
            )
        }
        return decode(audioBadgeSvgTemplate) ?: if (!audioBadgeSvgTemplate.isNullOrBlank()) {
            decode(null)
        } else null
    }

    /** 不读取配置地解析角标；显式空值须保留，以覆盖自动配音标记。 */
    internal fun badgeText(src: String): String {
        val options = listOf("badgeText", "badge", "hasAudio", "audioCount")
            .mapNotNull { key -> queryValueOrNull(src, key)?.let { key to it } }
            .toMap()
        return ParagraphBubbleTemplate.badgeText(options)
    }

    private fun resolveColor(
        config: BubblePackageManager.Config,
        status: String,
        overrideColor: String?
    ): String {
        val emphasis = status.equals("emphasis", true)
        val fallback = if (emphasis) {
            BubblePackageManager.DEFAULT_EMPHASIS_COLOR
        } else {
            BubblePackageManager.DEFAULT_NORMAL_COLOR
        }
        val themeColor = if (AppConfig.isNightTheme) {
            if (emphasis) config.nightEmphasisColor else config.nightNormalColor
        } else {
            if (emphasis) config.dayEmphasisColor else config.dayNormalColor
        }
        val value = overrideColor?.takeIf { it.isNotBlank() }
            ?: themeColor?.takeIf { it.isNotBlank() }
            ?: fallback
        return normalizeColor(value, fallback)
    }

    private fun normalizeColor(value: String?, fallback: String): String {
        if (value.isNullOrBlank()) return fallback
        return runCatching {
            val normalized = if (value.startsWith("#")) value else "#$value"
            Color.parseColor(normalized)
            normalized
        }.getOrDefault(fallback)
    }

    private fun displayText(src: String): String {
        return queryValue(src, "displayText")
            .ifBlank { queryValue(src, "num") }
    }

    private fun status(src: String): String {
        return queryValue(src, "status").ifBlank { "normal" }
    }

    private fun displayColor(src: String): String? {
        return queryValue(src, "displayColor")
            .ifBlank { queryValue(src, "color") }
            .takeIf { it.isNotBlank() }
    }

    private fun queryValue(src: String, key: String): String = queryValueOrNull(src, key).orEmpty()

    private fun queryValueOrNull(src: String, key: String): String? {
        val query = src.substringAfter('?', "")
        if (query.isBlank()) return null
        return query.split('&')
            .firstOrNull { it.substringBefore('=').equals(key, ignoreCase = true) }
            ?.substringAfter('=', "")
            ?.let(Uri::decode)
    }

}
