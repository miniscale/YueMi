package io.legado.app.ui.debug

import java.util.regex.Pattern

internal const val MAX_DEBUG_REGEX_INPUT = 32 * 1024
internal const val MAX_DEBUG_REGEX_PATTERN = 2 * 1024
internal const val MAX_DEBUG_REGEX_REPLACEMENT = 32 * 1024
internal const val MAX_DEBUG_REGEX_MATCHES = 1000
internal const val MAX_DEBUG_REGEX_GROUPS = 128
internal const val MAX_DEBUG_REGEX_RESULT_CHARS = 128 * 1024
internal const val MAX_DEBUG_REGEX_PREVIEW = 64 * 1024

internal data class RegexTestRequest(
    val input: String,
    val pattern: String,
    val replacement: String = "",
    val useRegex: Boolean = true,
    val ignoreCase: Boolean = false,
    val multiline: Boolean = false,
    val dotAll: Boolean = false
)

internal data class MatchResultData(
    val start: Int,
    val end: Int,
    val value: String,
    val groups: List<String> = emptyList()
)

internal data class RegexEvaluation(
    val matches: List<MatchResultData>,
    val replacedText: String?
)

/**
 * 以一次编译和一次匹配遍历收集有界的调试结果。
 *
 * 输入会在进入原生 ICU 前由 Android 转换为 String，因此 CharSequence 守卫或协程超时都无法中断单次原生 `find()` 调用。
 * 取消状态只在各次原生调用之间检查；共享执行器会一直占用工作槽，直到原生调用实际返回。
 * 替换文本按字面量处理，符合此页面的用途，不解析捕获组引用。
 * 输入、模式、替换文本、匹配数、捕获组数、结果字符总数及替换预览均有各自上限；匹配/捕获文本按 UTF-16 长度累计。
 *
 * @return 匹配列表，以及有匹配且替换文本非空时生成的字面量替换预览；其他情况预览为 `null`，空替换不表示删除。
 * @throws IllegalArgumentException 模式为空、任一限制被超过，或正则运算发生栈溢出。其他异常（含取消）继续向外传播。
 */
internal fun evaluateRegexTest(
    request: RegexTestRequest,
    checkCancellation: () -> Unit = {}
): RegexEvaluation {
    try {
        checkCancellation()
        require(request.input.length <= MAX_DEBUG_REGEX_INPUT) {
            "输入文本超过 $MAX_DEBUG_REGEX_INPUT 字符，请缩小范围"
        }
        require(request.pattern.isNotEmpty()) { "匹配模式不能为空" }
        require(request.pattern.length <= MAX_DEBUG_REGEX_PATTERN) {
            "匹配模式超过 $MAX_DEBUG_REGEX_PATTERN 字符，请缩小范围"
        }
        require(request.replacement.length <= MAX_DEBUG_REGEX_REPLACEMENT) {
            "替换文本超过 $MAX_DEBUG_REGEX_REPLACEMENT 字符，请缩小范围"
        }
        val matches = collectRegexMatches(request, checkCancellation)
        val replacedText = if (matches.isNotEmpty() && request.replacement.isNotEmpty()) {
            buildLiteralReplacement(request, matches, checkCancellation)
        } else {
            null
        }
        checkCancellation()
        return RegexEvaluation(matches, replacedText)
    } catch (error: StackOverflowError) {
        // 只将正则运算可能导致的栈溢出转换为可提示错误，不捕获其他 VM 错误。
        throw IllegalArgumentException("正则表达式过于复杂，已耗尽调用栈，请简化后重试", error)
    }
}

private fun collectRegexMatches(
    request: RegexTestRequest,
    checkCancellation: () -> Unit
): List<MatchResultData> {
    val results = ArrayList<MatchResultData>()
    var resultChars = 0
    fun boundedValue(start: Int, end: Int): String {
        if (start < 0) return ""
        val length = end - start
        require(length <= MAX_DEBUG_REGEX_RESULT_CHARS - resultChars) {
            "匹配及捕获组内容超过 $MAX_DEBUG_REGEX_RESULT_CHARS 字符，请缩小范围"
        }
        resultChars += length
        return request.input.substring(start, end)
    }
    fun checkMatchCount() {
        require(results.size < MAX_DEBUG_REGEX_MATCHES) {
            "匹配结果超过 $MAX_DEBUG_REGEX_MATCHES 项，请缩小输入范围"
        }
    }
    if (request.useRegex) {
        var flags = 0
        if (request.ignoreCase) flags = flags or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        if (request.multiline) flags = flags or Pattern.MULTILINE
        if (request.dotAll) flags = flags or Pattern.DOTALL
        val matcher = Pattern.compile(request.pattern, flags).matcher(request.input)
        val groupCount = matcher.groupCount()
        require(groupCount <= MAX_DEBUG_REGEX_GROUPS) {
            "捕获组超过 $MAX_DEBUG_REGEX_GROUPS 组，请简化表达式"
        }
        while (true) {
            checkCancellation()
            if (!matcher.find()) break
            checkCancellation()
            checkMatchCount()
            val start = matcher.start()
            val end = matcher.end()
            val value = boundedValue(start, end)
            val groups = ArrayList<String>(groupCount)
            for (group in 1..groupCount) {
                checkCancellation()
                groups.add(boundedValue(matcher.start(group), matcher.end(group)))
            }
            results.add(MatchResultData(start, end, value, groups))
        }
    } else {
        var startIndex = 0
        while (true) {
            checkCancellation()
            // 字面量模式沿用既有的区分大小写语义。
            val start = request.input.indexOf(request.pattern, startIndex)
            if (start < 0) break
            checkMatchCount()
            val end = start + request.pattern.length
            results.add(MatchResultData(start, end, boundedValue(start, end)))
            startIndex = end
        }
    }
    return results
}

private fun buildLiteralReplacement(
    request: RegexTestRequest,
    matches: List<MatchResultData>,
    checkCancellation: () -> Unit
): String {
    var outputLength = request.input.length.toLong()
    for (match in matches) {
        checkCancellation()
        outputLength += request.replacement.length.toLong() - (match.end - match.start)
    }
    // 分配或追加前先估算结果长度：零宽匹配会让替换文本按匹配次数重复扩张。
    require(outputLength <= MAX_DEBUG_REGEX_PREVIEW) {
        "替换预览超过 $MAX_DEBUG_REGEX_PREVIEW 字符，请缩小范围"
    }
    val builder = StringBuilder(outputLength.toInt())
    var lastIndex = 0
    for (match in matches) {
        checkCancellation()
        builder.append(request.input, lastIndex, match.start)
        builder.append(request.replacement)
        lastIndex = match.end
    }
    builder.append(request.input, lastIndex, request.input.length)
    return builder.toString()
}

/** 兼容入口，供既有的匹配数量上限回归测试调用。 */
internal fun findMatches(
    input: String,
    pattern: String,
    useRegex: Boolean,
    ignoreCase: Boolean,
    multiline: Boolean,
    dotAll: Boolean
): List<MatchResultData> = evaluateRegexTest(
    RegexTestRequest(input, pattern, useRegex = useRegex, ignoreCase = ignoreCase,
        multiline = multiline, dotAll = dotAll)
).matches
