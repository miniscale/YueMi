package io.legado.app.ui.debug

/**
 * 对常见的嵌套无界量词（如 `(a+)+`）进行线性时间的尽力检查。
 *
 * 这不是正则表达式安全校验器：有歧义的分支、反向引用及其他高开销模式仍可能通过。
 * 该检查只用于拦截每次编辑时自动执行的常见风险模式，要求改为显式测试；手动测试仍可使用完整正则语法。
 * 模式超过 [MAX_DEBUG_REGEX_PATTERN] 时也要求显式测试。词法扫描并不解析完整正则语法，不能据其返回 `false` 推断模式安全。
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
                // 懒惰/占有式后缀是量词修饰符，不是额外的嵌套量词。
                if (pattern.getOrNull(index) == '?' || pattern.getOrNull(index) == '+') index++
                continue
            }
            else -> lastAtomRepeated = false
        }
        index++
    }
    return false
}
