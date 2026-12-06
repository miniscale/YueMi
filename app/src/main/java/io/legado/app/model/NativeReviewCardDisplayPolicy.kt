package io.legado.app.model

/**
 * 阅读页卡片显示策略；隐藏开关与旧 SVG 转原生开关相互独立。
 * 无法识别的普通图片保留原图；专用 native 载体即使数据损坏仍走原生处理路径，避免交给网络链路。
 */
object NativeReviewCardDisplayPolicy {
    enum class Mode { HIDDEN, NATIVE, ORIGINAL }

    /** 在换行和高亮前移除已识别且被隐藏的卡片；实际移除后若剩余内容全空白则返回 null，未移除时原样返回。 */
    fun filterHidden(content: String, visibleKinds: Set<String>, convertLegacySvg: Boolean,
        parse: (String) -> NativeReviewCard.ParsedSource? = NativeReviewCard::parseSource,
    ): String? {
        val matcher = io.legado.app.constant.AppPattern.imgPattern.matcher(content)
        val output = StringBuffer()
        var changed = false
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            if (resolve(src, visibleKinds, convertLegacySvg, parse(src)) == Mode.HIDDEN) {
                matcher.appendReplacement(output, "")
                changed = true
            }
        }
        if (!changed) return content
        matcher.appendTail(output)
        return output.toString().takeUnless { it.isBlank() }
    }

    /** 已识别类型优先应用隐藏设置；native 载体始终由原生路径承接，旧 SVG 按转换开关分流。 */
    fun resolve(rawSrc: String, visibleKinds: Set<String>, convertLegacySvg: Boolean,
        parsed: NativeReviewCard.ParsedSource? = NativeReviewCard.parseSource(rawSrc),
    ): Mode {
        val nativeSource = NativeReviewCard.isNativeSource(rawSrc)
        val card = parsed?.card
        return when {
            card != null && card.kind !in visibleKinds -> Mode.HIDDEN
            nativeSource -> Mode.NATIVE
            card != null && convertLegacySvg -> Mode.NATIVE
            else -> Mode.ORIGINAL
        }
    }
}
