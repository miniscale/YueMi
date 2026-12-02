package io.legado.app.model

import com.google.gson.JsonObject
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader
import java.math.BigDecimal
import java.util.Collections

/** Versioned, immutable typography for each independently configurable review-card text item. */
object NativeReviewCardTypography {
    private const val MIN_SIZE_SP = 1f
    private const val MAX_SIZE_SP = 160f
    private const val MIN_LINE_SPACING = 0.8f
    private const val MAX_LINE_SPACING = 2f
    private const val MIN_PARAGRAPH_SPACING_DP = 0f
    private const val MAX_PARAGRAPH_SPACING_DP = 96f
    private const val MAX_JSON_LENGTH = 16_384

    enum class Item(val kind: String, val key: String) {
        GOD_REVIEW_LABEL("godReview", "label"),
        GOD_REVIEW_BODY("godReview", "body"),
        AUTHOR_REVIEW_LABEL("authorReview", "label"),
        AUTHOR_REVIEW_BODY("authorReview", "body"),
        AUTHOR_SAY_TITLE("authorSay", "title"),
        AUTHOR_SAY_BODY("authorSay", "body"),
        AUTHOR_SAY_GROUP_INTRO("authorSay", "groupIntro"),
        AUTHOR_SAY_GROUP_NAME("authorSay", "groupName"),
        AUTHOR_SAY_GROUP_TIPS("authorSay", "groupTips"),
        AUTHOR_SAY_GROUP_NUMBER("authorSay", "groupNumber"),
        AUTHOR_SAY_REPLY("authorSay", "reply"),
        AUTHOR_SAY_FOOTER("authorSay", "footer"),
        AUTHOR_SAY_RIBBON_BADGE("authorSay", "ribbonBadge"),
        CHAPTER_SAY_TITLE("chapterSay", "title"),
        CHAPTER_SAY_TOTAL_COUNT("chapterSay", "totalCount"),
        CHAPTER_SAY_USER_NAME("chapterSay", "userName"),
        CHAPTER_SAY_BODY("chapterSay", "body"),
        CHAPTER_SAY_TIME("chapterSay", "time"),
        CHAPTER_SAY_LIKES("chapterSay", "likes");

        val jsonKey: String get() = "$kind.$key"
        internal fun legacySize(baseSizeSp: Float, template: NativeReviewCardTemplate.Config): Float {
            val body = baseSizeSp * template.bodyTextScale
            return when (this) {
                GOD_REVIEW_LABEL, AUTHOR_REVIEW_LABEL, AUTHOR_SAY_TITLE,
                CHAPTER_SAY_TITLE, CHAPTER_SAY_USER_NAME -> body * template.titleTextScale
                AUTHOR_SAY_REPLY, AUTHOR_SAY_FOOTER, CHAPTER_SAY_TOTAL_COUNT,
                CHAPTER_SAY_TIME, CHAPTER_SAY_LIKES -> body * template.detailTextScale
                AUTHOR_SAY_RIBBON_BADGE -> body * template.titleTextScale * 0.8f * 0.95f
                else -> body
            }
        }
    }

    data class Style(
        val sizeSp: Float = 16f,
        val lineSpacingMultiplier: Float = 1f,
        val paragraphSpacingDp: Float = 0f,
    ) {
        init {
            require(sizeSp.isFinite() && sizeSp in MIN_SIZE_SP..MAX_SIZE_SP)
            require(lineSpacingMultiplier.isFinite() && lineSpacingMultiplier in MIN_LINE_SPACING..MAX_LINE_SPACING)
            require(paragraphSpacingDp.isFinite() && paragraphSpacingDp in MIN_PARAGRAPH_SPACING_DP..MAX_PARAGRAPH_SPACING_DP)
        }
    }

    /** All 19 known items are required so snapshots cannot silently inherit an unrelated style. */
    class Config(styles: Map<Item, Style> = defaultStyles()) {
        val styles: Map<Item, Style> = Collections.unmodifiableMap(styles.toMap())

        init { require(this.styles.keys == Item.values().toSet()) }

        operator fun get(item: Item): Style = styles.getValue(item)

        fun withStyle(item: Item, style: Style): Config = Config(styles + (item to style))

        override fun equals(other: Any?): Boolean = other is Config && styles == other.styles
        override fun hashCode(): Int = styles.hashCode()
        override fun toString(): String = "Config(styles=$styles)"

        /** Deterministic strict v2 JSON used for persistence and cache snapshots. */
        fun toJson(): String = JsonObject().apply {
            addProperty("v", 2)
            add("items", JsonObject().apply {
                Item.values().forEach { item ->
                    val style = this@Config[item]
                    add(item.jsonKey, JsonObject().apply {
                        addProperty("sizeSp", style.sizeSp)
                        addProperty("lineSpacingMultiplier", style.lineSpacingMultiplier)
                        addProperty("paragraphSpacingDp", style.paragraphSpacingDp)
                    })
                }
            })
        }.toString()
    }

    /** Materializes legacy effective sizes once; new styles no longer share a scale. */
    fun fromLegacy(sizeSp: Float, template: NativeReviewCardTemplate.Config): Config {
        require(sizeSp.isFinite() && sizeSp in 10f..40f)
        return Config(Item.values().associateWith { item -> Style(item.legacySize(sizeSp, template)) })
    }

    /** Null/blank selects defaults; malformed, incomplete, duplicate, unknown or unsupported JSON rejects. */
    fun parse(raw: String?): Config? {
        if (raw.isNullOrBlank()) return Config()
        if (raw.length > MAX_JSON_LENGTH) return null
        return try {
            JsonReader(StringReader(raw)).use { reader ->
                reader.strictness = Strictness.STRICT
                require(reader.peek() == JsonToken.BEGIN_OBJECT)
                reader.beginObject()
                val seen = hashSetOf<String>()
                var version: Int? = null
                var items: Map<Item, ParsedStyle>? = null
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(seen.add(name))
                    when (name) {
                        "v" -> {
                            require(reader.peek() == JsonToken.NUMBER)
                            version = when (reader.nextString()) {
                                "1" -> 1
                                "2" -> 2
                                else -> error("Unsupported typography version")
                            }
                        }
                        "items" -> items = readItems(reader)
                        else -> error("Unknown typography field")
                    }
                }
                reader.endObject()
                require(version != null && seen.size == 2 && reader.peek() == JsonToken.END_DOCUMENT)
                Config(requireNotNull(items).mapValues { (_, parsed) ->
                    require(parsed.hasParagraphSpacing == (version == 2))
                    parsed.style
                })
            }
        } catch (_: Exception) {
            null
        }
    }

    private data class ParsedStyle(val style: Style, val hasParagraphSpacing: Boolean)

    private fun readItems(reader: JsonReader): Map<Item, ParsedStyle> {
        require(reader.peek() == JsonToken.BEGIN_OBJECT)
        reader.beginObject()
        val result = LinkedHashMap<Item, ParsedStyle>()
        val names = hashSetOf<String>()
        while (reader.hasNext()) {
            val name = reader.nextName()
            require(names.add(name))
            val item = Item.values().firstOrNull { it.jsonKey == name } ?: error("Unknown typography item")
            require(reader.peek() == JsonToken.BEGIN_OBJECT)
            reader.beginObject()
            val props = hashSetOf<String>()
            var size: Float? = null
            var spacing: Float? = null
            var paragraphSpacing: Float? = null
            while (reader.hasNext()) {
                val prop = reader.nextName()
                require(props.add(prop) && reader.peek() == JsonToken.NUMBER)
                when (prop) {
                    "sizeSp" -> size = readBoundedNumber(reader, MIN_SIZE_SP, MAX_SIZE_SP)
                    "lineSpacingMultiplier" -> spacing = readBoundedNumber(reader, MIN_LINE_SPACING, MAX_LINE_SPACING)
                    "paragraphSpacingDp" -> paragraphSpacing = readBoundedNumber(reader, MIN_PARAGRAPH_SPACING_DP, MAX_PARAGRAPH_SPACING_DP)
                    else -> error("Unknown typography style field")
                }
            }
            reader.endObject()
            require(props.size == if (paragraphSpacing == null) 2 else 3)
            result[item] = ParsedStyle(
                Style(requireNotNull(size), requireNotNull(spacing), paragraphSpacing ?: 0f),
                hasParagraphSpacing = paragraphSpacing != null,
            )
        }
        reader.endObject()
        require(result.keys == Item.values().toSet())
        return result
    }

    private fun readBoundedNumber(reader: JsonReader, min: Float, max: Float): Float {
        val exact = BigDecimal(reader.nextString())
        require(exact >= BigDecimal(min.toString()) && exact <= BigDecimal(max.toString()))
        return exact.toFloat().also { require(it.isFinite()) }
    }

    private fun defaultStyles(): Map<Item, Style> = Item.values().associateWith { item ->
        Style(when (item) {
            Item.AUTHOR_SAY_REPLY, Item.AUTHOR_SAY_FOOTER,
            Item.CHAPTER_SAY_TOTAL_COUNT, Item.CHAPTER_SAY_TIME, Item.CHAPTER_SAY_LIKES -> 13.6f
            Item.AUTHOR_SAY_RIBBON_BADGE -> 12.16f
            else -> 16f
        })
    }
}
