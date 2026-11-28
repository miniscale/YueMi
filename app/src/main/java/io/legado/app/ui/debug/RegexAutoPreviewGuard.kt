package io.legado.app.ui.debug

/**
 * A linear, best-effort guard for common nested unbounded quantifiers such as (a+)+.
 *
 * This is deliberately not a regex safety validator: ambiguous alternations, backreferences and
 * other expensive patterns remain possible. It only asks for an explicit test instead of running
 * these common hazards on every edit. The full regex language remains available in manual mode.
 */
internal fun requiresExplicitRegexTest(pattern: String): Boolean {
    if (pattern.length > MAX_DEBUG_REGEX_PATTERN) return true
    val repeatedInGroup = ArrayList<Boolean>()
    var lastAtomRepeated = false
    var classDepth = 0
    var quoted = false
    var index = 0
    while (index < pattern.length) {
        val char = pattern[index]
        if (quoted) {
            if (char == '\\' && pattern.getOrNull(index + 1) == 'E') {
                quoted = false
                index += 2
            } else {
                index++
            }
            lastAtomRepeated = false
            continue
        }
        if (char == '\\') {
            if (classDepth == 0 && pattern.getOrNull(index + 1) == 'Q') quoted = true
            index += 2
            lastAtomRepeated = false
            continue
        }
        if (classDepth > 0) {
            if (char == '[') classDepth++
            if (char == ']') classDepth--
            index++
            lastAtomRepeated = false
            continue
        }
        when (char) {
            '[' -> {
                classDepth = 1
                lastAtomRepeated = false
            }
            '(' -> {
                repeatedInGroup.add(false)
                lastAtomRepeated = false
            }
            ')' -> {
                lastAtomRepeated = if (repeatedInGroup.isNotEmpty()) {
                    repeatedInGroup.removeAt(repeatedInGroup.lastIndex)
                } else {
                    false
                }
                if (lastAtomRepeated && repeatedInGroup.isNotEmpty()) {
                    repeatedInGroup[repeatedInGroup.lastIndex] = true
                }
            }
            '*', '+', '{' -> {
                var end = index
                var unbounded = char != '{'
                if (char == '{') {
                    var cursor = index + 1
                    while (pattern.getOrNull(cursor)?.let { it in '0'..'9' } == true) cursor++
                    if (cursor > index + 1 && pattern.getOrNull(cursor) == ',') {
                        cursor++
                        unbounded = pattern.getOrNull(cursor) == '}'
                        while (pattern.getOrNull(cursor)?.let { it in '0'..'9' } == true) cursor++
                    }
                    if (pattern.getOrNull(cursor) == '}') end = cursor
                }
                if (unbounded) {
                    if (lastAtomRepeated) return true
                    if (repeatedInGroup.isNotEmpty()) {
                        repeatedInGroup[repeatedInGroup.lastIndex] = true
                    }
                }
                lastAtomRepeated = false
                index = end + 1
                // Reluctant/possessive suffixes are modifiers, not nested quantifiers.
                if (pattern.getOrNull(index) == '?' || pattern.getOrNull(index) == '+') index++
                continue
            }
            else -> lastAtomRepeated = false
        }
        index++
    }
    return false
}
