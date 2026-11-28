package io.legado.app.model

import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.math.BigDecimal

/**
 * 原生评论卡片的有界 v1 样式与标签模板。只处理 JVM 数据，不读取 Android、阅读配置或资源。
 *
 * 模板不能替换评论正文、群说明和作者页尾，也不能添加布局节点；这些内容始终由原生全文排版。
 * 未提供的字段沿用当前卡片样式，未知字段和非法占位符整份拒绝，避免拼写错误被静默忽略。
 */
object NativeReviewCardTemplate {
    private const val MAX_RAW_LENGTH = 32_768
    private const val MAX_TEMPLATE_LENGTH = 512
    private val placeholder = Regex("\\$\\{([^{}]*)\\}")

    /**
     * 不可变绘制配置。Em 数值相对缩放后的正文字号，范围为 0..4；正文缩放相对阅读字号，
     * 标题、详情缩放相对正文字号，三者范围均为 0.5..2。直接构造和 [copy] 也执行验证。
     *
     * 只允许字段对应的占位符：authorSayTitle 使用 authorName，chapterSayTitle 使用 totalCount，
     * replyCount 使用 replyCount，groupNumber 使用 number，reviewDetails 使用 time/agreeAmount，
     * reviewDetailsNoTime 使用 agreeAmount。其余标题只接受纯文字。每个标签至多 512 UTF-16 字符。
     * 时间为空时使用 reviewDetailsNoTime，使默认卡片不会产生多余分隔符。头像支持独立的字面 HTTP(S) 图片缓存，缺图时使用作者名首字占位。
     */
    data class Config(
        val paddingEm: Float = 0.75f,
        val gapEm: Float = 0.55f,
        val cornerRadiusEm: Float = 0.5f,
        val bodyTextScale: Float = 1f,
        val titleTextScale: Float = 1f,
        val detailTextScale: Float = 0.85f,
        val showAvatar: Boolean = true,
        val godReviewTitle: String = "神评",
        val authorReviewTitle: String = "作家评论",
        val authorSayTitle: String = "\${authorName}",
        val chapterSayTitle: String = "本章说",
        val replyCount: String = "查看\${replyCount}条回复 >",
        val groupNumber: String = "\${number}, 申请加群",
        val reviewDetails: String = "\${time} · 赞 \${agreeAmount}",
        val reviewDetailsNoTime: String = "赞 \${agreeAmount}"
    ) {
        init {
            for (value in listOf(paddingEm, gapEm, cornerRadiusEm)) {
                require(value.isFinite() && value in 0f..4f)
            }
            for (value in listOf(bodyTextScale, titleTextScale, detailTextScale)) {
                require(value.isFinite() && value in 0.5f..2f)
            }
            validateTemplate(godReviewTitle, emptySet())
            validateTemplate(authorReviewTitle, emptySet())
            validateTemplate(authorSayTitle, setOf("authorName"))
            validateTemplate(chapterSayTitle, setOf("totalCount"))
            validateTemplate(replyCount, setOf("replyCount"))
            validateTemplate(groupNumber, setOf("number"))
            validateTemplate(reviewDetails, setOf("time", "agreeAmount"))
            validateTemplate(reviewDetailsNoTime, setOf("agreeAmount"))
        }

        /** Complete, deterministic v1 JSON, including fields unused by a particular card kind. */
        fun toJson(): String = JsonObject().apply {
            addProperty("v", 1)
            addProperty("paddingEm", paddingEm)
            addProperty("gapEm", gapEm)
            addProperty("cornerRadiusEm", cornerRadiusEm)
            addProperty("bodyTextScale", bodyTextScale)
            addProperty("titleTextScale", titleTextScale)
            addProperty("detailTextScale", detailTextScale)
            addProperty("showAvatar", showAvatar)
            addProperty("godReviewTitle", godReviewTitle)
            addProperty("authorReviewTitle", authorReviewTitle)
            addProperty("authorSayTitle", authorSayTitle)
            addProperty("chapterSayTitle", chapterSayTitle)
            addProperty("replyCount", replyCount)
            addProperty("groupNumber", groupNumber)
            addProperty("reviewDetails", reviewDetails)
            addProperty("reviewDetailsNoTime", reviewDetailsNoTime)
        }.toString()
    }

    /** Editable JSON for the existing default appearance; no global configuration is consulted. */
    fun defaultJson(): String = Config().toJson()

    /**
     * Null/blank selects defaults. Nonblank input requires v:1; malformed, oversized, unknown,
     * duplicate, mistyped or out-of-range fields return null. Input is bounded before JSON parsing.
     */
    fun parse(raw: String?): Config? {
        if (raw.isNullOrBlank()) return Config()
        if (raw.length > MAX_RAW_LENGTH) return null
        return try {
            JsonReader(StringReader(raw)).use { reader ->
                reader.strictness = Strictness.STRICT
                require(reader.peek() == JsonToken.BEGIN_OBJECT)
                reader.beginObject()
                val names = HashSet<String>()
                var config = Config()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(names.add(name))
                    config = when (name) {
                        "v" -> {
                            require(reader.peek() == JsonToken.NUMBER && reader.nextString() == "1")
                            config
                        }
                        "paddingEm" -> config.copy(paddingEm = readNumber(reader, 0f, 4f))
                        "gapEm" -> config.copy(gapEm = readNumber(reader, 0f, 4f))
                        "cornerRadiusEm" -> config.copy(cornerRadiusEm = readNumber(reader, 0f, 4f))
                        "bodyTextScale" -> config.copy(bodyTextScale = readNumber(reader, 0.5f, 2f))
                        "titleTextScale" -> config.copy(titleTextScale = readNumber(reader, 0.5f, 2f))
                        "detailTextScale" -> config.copy(detailTextScale = readNumber(reader, 0.5f, 2f))
                        "showAvatar" -> {
                            require(reader.peek() == JsonToken.BOOLEAN)
                            config.copy(showAvatar = reader.nextBoolean())
                        }
                        "godReviewTitle" -> config.copy(godReviewTitle = readString(reader))
                        "authorReviewTitle" -> config.copy(authorReviewTitle = readString(reader))
                        "authorSayTitle" -> config.copy(authorSayTitle = readString(reader))
                        "chapterSayTitle" -> config.copy(chapterSayTitle = readString(reader))
                        "replyCount" -> config.copy(replyCount = readString(reader))
                        "groupNumber" -> config.copy(groupNumber = readString(reader))
                        "reviewDetails" -> config.copy(reviewDetails = readString(reader))
                        "reviewDetailsNoTime" -> config.copy(reviewDetailsNoTime = readString(reader))
                        else -> error("Unknown template field")
                    }
                }
                reader.endObject()
                require("v" in names && reader.peek() == JsonToken.END_DOCUMENT)
                config
            }
        } catch (_: Exception) {
            null
        }
    }

    // Only template tokens are scanned; substituted source text is never interpreted as a template.
    internal fun format(template: String, values: Map<String, String>): String = placeholder.replace(template) {
        requireNotNull(values[it.groupValues[1]])
    }

    private fun readString(reader: JsonReader): String {
        require(reader.peek() == JsonToken.STRING)
        return reader.nextString()
    }

    private fun readNumber(reader: JsonReader, min: Float, max: Float): Float {
        require(reader.peek() == JsonToken.NUMBER)
        // Compare exact decimals before Float conversion can round a value across the boundary.
        val decimal = BigDecimal(reader.nextString())
        require(decimal >= BigDecimal(min.toString()) && decimal <= BigDecimal(max.toString()))
        return decimal.toFloat().also { require(it.isFinite()) }
    }

    private fun validateTemplate(text: String, allowed: Set<String>) {
        require(text.length <= MAX_TEMPLATE_LENGTH)
        var index = 0
        while (index < text.length) {
            val char = text[index++]
            if (char.isHighSurrogate()) {
                require(index < text.length && text[index++].isLowSurrogate())
            } else {
                require(!char.isLowSurrogate())
            }
        }
        index = 0
        while (true) {
            val start = text.indexOf("\${", index)
            if (start < 0) break
            val end = text.indexOf('}', start + 2)
            require(end >= 0 && text.substring(start + 2, end) in allowed)
            index = end + 1
        }
    }
}
