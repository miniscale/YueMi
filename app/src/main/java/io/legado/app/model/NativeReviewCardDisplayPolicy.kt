package io.legado.app.model

/**
 * Reader-only display decisions. Hiding is independent of legacy SVG conversion; unidentifiable
 * images remain on the original image path rather than guessing a card type from their content.
 */
object NativeReviewCardDisplayPolicy {
    enum class Mode { HIDDEN, NATIVE, ORIGINAL }

    /** Removes only identified hidden cards before wrapping/highlighting; null removes their empty paragraph. */
    fun filterHidden(content: String, visibleKinds: Set<String>, convertLegacySvg: Boolean): String? {
        val matcher = io.legado.app.constant.AppPattern.imgPattern.matcher(content)
        val output = StringBuffer()
        var changed = false
        while (matcher.find()) {
            val src = matcher.group(1) ?: continue
            if (resolve(src, visibleKinds, convertLegacySvg) == Mode.HIDDEN) {
                matcher.appendReplacement(output, "")
                changed = true
            }
        }
        if (!changed) return content
        matcher.appendTail(output)
        return output.toString().takeUnless { it.isBlank() }
    }

    fun resolve(rawSrc: String, visibleKinds: Set<String>, convertLegacySvg: Boolean): Mode {
        val nativeSource = NativeReviewCard.isNativeSource(rawSrc)
        val card = NativeReviewCard.parse(rawSrc)
        return when {
            card != null && card.kind !in visibleKinds -> Mode.HIDDEN
            nativeSource -> Mode.NATIVE
            card != null && convertLegacySvg -> Mode.NATIVE
            else -> Mode.ORIGINAL
        }
    }
}
