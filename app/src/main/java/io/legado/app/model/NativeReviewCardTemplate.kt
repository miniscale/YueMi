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
    private val cardKinds = listOf("godReview", "authorReview", "authorSay", "chapterSay")
    private val colorKeys = NativeReviewCardTypography.Item.values().map { it.jsonKey }.toSet()
    private val contentSpacingKeys = colorKeys.filter {
        (it.startsWith("authorSay.") || it.startsWith("chapterSay.")) && it != "authorSay.ribbonBadge"
    }.toSet()
    private val hexColor = Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")

    /** 可选的日间/夜间颜色覆盖；null 或空白表示沿用渲染器已有颜色。 */
    data class ThemeColor(val day: String? = null, val night: String? = null) {
        init {
            listOfNotNull(day, night).forEach { require(it.isBlank() || hexColor.matches(it)) }
        }

        internal fun resolve(isNight: Boolean, fallback: Int): Int {
            val value = (if (isNight) night else day)?.takeIf(String::isNotBlank) ?: return fallback
            val bits = value.substring(1).toLong(16)
            return (if (value.length == 7) bits or 0xFF000000L else bits).toInt()
        }
    }

    /** 内容块的上下留白；下方缺省时继承该项原有段间距。 */
    data class ContentSpacing(val topDp: Float? = null, val bottomDp: Float? = null) {
        init {
            for (value in listOfNotNull(topDp, bottomDp)) require(value.isFinite() && value in 0f..96f)
        }
    }

    /** 头像行的独立 dp 配置；缺省项保留历史大小、名字间距及圆形裁剪。 */
    data class AvatarStyle(
        val sizeDp: Float? = null,
        val gapDp: Float? = null,
        val cornerRadiusDp: Float? = null,
    ) {
        init {
            require(sizeDp == null || sizeDp.isFinite() && sizeDp in 8f..96f)
            require(gapDp == null || gapDp.isFinite() && gapDp in 0f..96f)
            require(cornerRadiusDp == null || cornerRadiusDp.isFinite() && cornerRadiusDp in 0f..48f)
        }
    }

    /** 同组卡片的可选几何覆盖；缺省字段逐项沿用旧的全局尺寸。 */
    data class Geometry(
        val paddingEm: Float? = null,
        val gapEm: Float? = null,
        val cornerRadiusEm: Float? = null,
    ) {
        init {
            for (value in listOfNotNull(paddingEm, gapEm, cornerRadiusEm)) {
                require(value.isFinite() && value in 0f..4f)
            }
        }
    }

    /** 神评与作者评共用 review，作家说与本章说共用 discussion。 */
    data class Appearance(val review: Geometry? = null, val discussion: Geometry? = null)

    /** 已逐项回退到全局值的绘制尺寸，单位仍相对当前正文大小。 */
    data class ResolvedAppearance(val paddingEm: Float, val gapEm: Float, val cornerRadiusEm: Float)

    /** 可选分隔线几何参数；尺寸为 null 时沿用渲染器历史默认值。 */
    data class Divider(
        val lengthRatio: Float? = null,
        val thicknessDp: Float? = null,
        val verticalSpacingDp: Float? = null,
        val color: ThemeColor = ThemeColor(),
    ) {
        init {
            require(lengthRatio == null || lengthRatio.isFinite() && lengthRatio in 0f..1f)
            require(thicknessDp == null || thicknessDp.isFinite() && thicknessDp in 0f..16f)
            require(verticalSpacingDp == null || verticalSpacingDp.isFinite() && verticalSpacingDp in 0f..96f)
        }
    }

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
        val showAuthorAvatar: Boolean? = null,
        val showChapterAvatar: Boolean? = null,
        val textColors: Map<String, ThemeColor> = emptyMap(),
        val cardBackground: Map<String, ThemeColor> = emptyMap(),
        val divider: Divider = Divider(),
        val godReviewTitle: String = "神评",
        val authorReviewTitle: String = "作家评论",
        val authorSayTitle: String = "\${authorName}",
        val chapterSayTitle: String = "本章说",
        val replyCount: String = "查看\${replyCount}条回复 >",
        val groupNumber: String = "\${number}, 申请加群",
        val reviewDetails: String = "\${time} · 赞 \${agreeAmount}",
        val reviewDetailsNoTime: String = "赞 \${agreeAmount}",
        val appearance: Appearance = Appearance(),
        val avatars: Map<String, AvatarStyle> = emptyMap(),
        val contentSpacing: Map<String, ContentSpacing> = emptyMap(),
    ) {
        init {
            for (value in listOf(paddingEm, gapEm, cornerRadiusEm)) {
                require(value.isFinite() && value in 0f..4f)
            }
            for (value in listOf(bodyTextScale, titleTextScale, detailTextScale)) {
                require(value.isFinite() && value in 0.5f..2f)
            }
            require(contentSpacing.keys.all { it in contentSpacingKeys })
            require(textColors.keys.all { it in colorKeys })
            require(cardBackground.keys.all { it in cardKinds })
            require(avatars.keys.all { it == "authorSay" || it == "chapterSay" })
            validateTemplate(godReviewTitle, emptySet())
            validateTemplate(authorReviewTitle, emptySet())
            validateTemplate(authorSayTitle, setOf("authorName"))
            validateTemplate(chapterSayTitle, setOf("totalCount"))
            validateTemplate(replyCount, setOf("replyCount"))
            validateTemplate(groupNumber, setOf("number"))
            validateTemplate(reviewDetails, setOf("time", "agreeAmount"))
            validateTemplate(reviewDetailsNoTime, setOf("agreeAmount"))
        }

        /** 按卡片组读取外观；每个未设置的尺寸独立回退到旧全局配置。 */
        fun appearanceFor(kind: String): ResolvedAppearance {
            val geometry = when (kind) {
                "godReview", "authorReview" -> appearance.review
                "authorSay", "chapterSay" -> appearance.discussion
                else -> null
            }
            return ResolvedAppearance(
                geometry?.paddingEm ?: paddingEm,
                geometry?.gapEm ?: gapEm,
                geometry?.cornerRadiusEm ?: cornerRadiusEm,
            )
        }

        /** 按卡片类型解析头像开关；类型专属值缺省时回退到全局 [showAvatar]。 */
        fun avatarVisibleFor(kind: String): Boolean = when (kind) {
            "authorSay" -> showAuthorAvatar ?: showAvatar
            "chapterSay" -> showChapterAvatar ?: showAvatar
            else -> showAvatar
        }

        /** 输出完整且确定性的 v1 JSON，即使某卡片类型不会使用其中部分字段也照常写出。 */
        fun toJson(): String = JsonObject().apply {
            addProperty("v", 1)
            addProperty("paddingEm", paddingEm)
            addProperty("gapEm", gapEm)
            addProperty("cornerRadiusEm", cornerRadiusEm)
            if (appearance.review != null || appearance.discussion != null) {
                add("appearance", JsonObject().apply {
                    appearance.review?.let { add("review", it.toJson()) }
                    appearance.discussion?.let { add("discussion", it.toJson()) }
                })
            }
            addProperty("bodyTextScale", bodyTextScale)
            addProperty("titleTextScale", titleTextScale)
            addProperty("detailTextScale", detailTextScale)
            addProperty("showAvatar", showAvatar)
            showAuthorAvatar?.let { addProperty("showAuthorAvatar", it) }
            showChapterAvatar?.let { addProperty("showChapterAvatar", it) }
            if (avatars.isNotEmpty()) {
                add("avatars", JsonObject().apply {
                    for (kind in listOf("authorSay", "chapterSay")) {
                        avatars[kind]?.let { style -> add(kind, JsonObject().apply {
                            style.sizeDp?.let { addProperty("sizeDp", it) }
                            style.gapDp?.let { addProperty("gapDp", it) }
                            style.cornerRadiusDp?.let { addProperty("cornerRadiusDp", it) }
                        }) }
                    }
                })
            }
            if (contentSpacing.isNotEmpty()) add("contentSpacing", JsonObject().apply {
                contentSpacing.keys.sorted().forEach { key ->
                    val spacing = contentSpacing.getValue(key)
                    add(key, JsonObject().apply {
                        spacing.topDp?.let { addProperty("topDp", it) }
                        spacing.bottomDp?.let { addProperty("bottomDp", it) }
                    })
                }
            })
            addColors("textColors", colorKeys.sorted(), textColors)
            addColors("cardBackground", cardKinds, cardBackground)
            add("divider", JsonObject().apply {
                divider.lengthRatio?.let { addProperty("lengthRatio", it) }
                divider.thicknessDp?.let { addProperty("thicknessDp", it) }
                divider.verticalSpacingDp?.let { addProperty("verticalSpacingDp", it) }
                add("color", divider.color.toJson())
            })
            addProperty("godReviewTitle", godReviewTitle)
            addProperty("authorReviewTitle", authorReviewTitle)
            addProperty("authorSayTitle", authorSayTitle)
            addProperty("chapterSayTitle", chapterSayTitle)
            addProperty("replyCount", replyCount)
            addProperty("groupNumber", groupNumber)
            addProperty("reviewDetails", reviewDetails)
            addProperty("reviewDetailsNoTime", reviewDetailsNoTime)
        }.toString()

        private fun JsonObject.addColors(name: String, keys: List<String>, values: Map<String, ThemeColor>) {
            if (values.isEmpty()) return
            add(name, JsonObject().apply {
                keys.filter { it in values }.forEach { key -> add(key, values.getValue(key).toJson()) }
            })
        }
    }

    /** 输出当前默认外观的可编辑 JSON；不读取全局配置，便于预览和持久化。 */
    fun defaultJson(): String = Config().toJson()

    /**
     * null 或空白选择默认值。非空输入必须声明 v:1；损坏、超长、未知、重复、类型错误或越界字段均返回 null。
     * JSON 解析前先限制输入长度。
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
                        "showAvatar" -> config.copy(showAvatar = readBoolean(reader))
                        "showAuthorAvatar" -> config.copy(showAuthorAvatar = readNullableBoolean(reader))
                        "showChapterAvatar" -> config.copy(showChapterAvatar = readNullableBoolean(reader))
                        "textColors" -> config.copy(textColors = readColorMap(reader, colorKeys))
                        "cardBackground" -> config.copy(cardBackground = readColorMap(reader, cardKinds.toSet()))
                        "divider" -> config.copy(divider = readDivider(reader))
                        "appearance" -> config.copy(appearance = readAppearance(reader))
                        "avatars" -> config.copy(avatars = readAvatars(reader))
                        "contentSpacing" -> config.copy(contentSpacing = readContentSpacing(reader))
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

    // 只扫描模板本身的占位符；替换进去的源文本不会再次被当作模板解析。
    internal fun format(template: String, values: Map<String, String>): String = placeholder.replace(template) {
        requireNotNull(values[it.groupValues[1]])
    }

    private fun ThemeColor.toJson() = JsonObject().apply {
        day?.let { addProperty("day", it) }
        night?.let { addProperty("night", it) }
    }

    private fun readNullableBoolean(reader: JsonReader): Boolean? {
        if (reader.peek() == JsonToken.NULL) {
            reader.nextNull()
            return null
        }
        return readBoolean(reader)
    }

    private fun readBoolean(reader: JsonReader): Boolean {
        require(reader.peek() == JsonToken.BOOLEAN)
        return reader.nextBoolean()
    }

    private fun readColorMap(reader: JsonReader, allowed: Set<String>): Map<String, ThemeColor> {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val result = linkedMapOf<String, ThemeColor>()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(key in allowed && key !in result)
            result[key] = readThemeColor(reader)
        }
        reader.endObject()
        return result
    }

    private fun readThemeColor(reader: JsonReader): ThemeColor {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val names = hashSetOf<String>()
        var day: String? = null
        var night: String? = null
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            when (name) {
                "day" -> day = readString(reader)
                "night" -> night = readString(reader)
                else -> error("Unknown theme color field")
            }
        }
        reader.endObject()
        return ThemeColor(day, night)
    }

    private fun Geometry.toJson() = JsonObject().apply {
        paddingEm?.let { addProperty("paddingEm", it) }
        gapEm?.let { addProperty("gapEm", it) }
        cornerRadiusEm?.let { addProperty("cornerRadiusEm", it) }
    }

    private fun readContentSpacing(reader: JsonReader): Map<String, ContentSpacing> {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val result = linkedMapOf<String, ContentSpacing>()
        while (reader.hasNext()) {
            val key = reader.nextName()
            require(key in contentSpacingKeys && key !in result)
            require(reader.peek() == JsonToken.BEGIN_OBJECT)
            reader.beginObject()
            val names = hashSetOf<String>()
            var spacing = ContentSpacing()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(names.add(name))
                spacing = when (name) {
                    "topDp" -> spacing.copy(topDp = readNumber(reader, 0f, 96f))
                    "bottomDp" -> spacing.copy(bottomDp = readNumber(reader, 0f, 96f))
                    else -> error("Unknown content spacing field")
                }
            }
            reader.endObject()
            result[key] = spacing
        }
        reader.endObject()
        return result
    }

    private fun readAvatars(reader: JsonReader): Map<String, AvatarStyle> {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val styles = linkedMapOf<String, AvatarStyle>()
        while (reader.hasNext()) {
            val kind = reader.nextName()
            require((kind == "authorSay" || kind == "chapterSay") && kind !in styles)
            require(reader.peek() == JsonToken.BEGIN_OBJECT)
            reader.beginObject()
            val names = hashSetOf<String>()
            var style = AvatarStyle()
            while (reader.hasNext()) {
                val name = reader.nextName()
                require(names.add(name))
                style = when (name) {
                    "sizeDp" -> style.copy(sizeDp = readNumber(reader, 8f, 96f))
                    "gapDp" -> style.copy(gapDp = readNumber(reader, 0f, 96f))
                    "cornerRadiusDp" -> style.copy(cornerRadiusDp = readNumber(reader, 0f, 48f))
                    else -> error("Unknown avatar style field")
                }
            }
            reader.endObject()
            styles[kind] = style
        }
        reader.endObject()
        return styles
    }

    private fun readAppearance(reader: JsonReader): Appearance {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val names = hashSetOf<String>()
        var appearance = Appearance()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            appearance = when (name) {
                "review" -> appearance.copy(review = readGeometry(reader))
                "discussion" -> appearance.copy(discussion = readGeometry(reader))
                else -> error("Unknown appearance group")
            }
        }
        reader.endObject()
        return appearance
    }

    private fun readGeometry(reader: JsonReader): Geometry {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val names = hashSetOf<String>()
        var geometry = Geometry()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            geometry = when (name) {
                "paddingEm" -> geometry.copy(paddingEm = readNumber(reader, 0f, 4f))
                "gapEm" -> geometry.copy(gapEm = readNumber(reader, 0f, 4f))
                "cornerRadiusEm" -> geometry.copy(cornerRadiusEm = readNumber(reader, 0f, 4f))
                else -> error("Unknown appearance geometry field")
            }
        }
        reader.endObject()
        return geometry
    }

    private fun readDivider(reader: JsonReader): Divider {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val names = hashSetOf<String>()
        var length: Float? = null
        var thickness: Float? = null
        var spacing: Float? = null
        var color = ThemeColor()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            when (name) {
                "lengthRatio" -> length = readNumber(reader, 0f, 1f)
                "thicknessDp" -> thickness = readNumber(reader, 0f, 16f)
                "verticalSpacingDp" -> spacing = readNumber(reader, 0f, 96f)
                "color" -> color = readThemeColor(reader)
                else -> error("Unknown divider field")
            }
        }
        reader.endObject()
        return Divider(length, thickness, spacing, color)
    }

    private fun readString(reader: JsonReader): String {
        require(reader.peek() == JsonToken.STRING)
        return reader.nextString()
    }

    private fun readNumber(reader: JsonReader, min: Float, max: Float): Float {
        require(reader.peek() == JsonToken.NUMBER)
        // 先比较精确小数，再转 Float，避免越界值因舍入落回允许范围而被接受。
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
