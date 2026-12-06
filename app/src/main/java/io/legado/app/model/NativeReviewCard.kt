package io.legado.app.model

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import okio.ByteString.Companion.decodeBase64
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * 评论图片尾部 URL 选项中的纯数据协议，兼容 SVG 及不携带图片的 native://review。
 * 解析不求值脚本，也不访问头像或 actionUrl。
 *
 * 只有完整、受限的 v1 元数据才接受；[hasMetadata] 与 [parse] 分离，让损坏元数据
 * 不会误认成旧式段评气泡。列表或正文超限时整卡拒绝，绝不截断内容；旧 SVG 可回退原图，
 * 纯原生卡片无法完整排版时使用 [fallbackText] 交回正文分页。
 */
object NativeReviewCard {
    private const val MAX_RAW_SIZE = 2_097_152
    private const val MAX_ENCODED_SIZE = 131_072
    private const val MAX_DECODED_SIZE = 98_304
    private const val MAX_OPTIONS_SIZE = 147_456
    private const val MAX_TEXT_LENGTH = 16_384
    private const val MAX_LABEL_LENGTH = 1_024
    private const val MAX_URL_LENGTH = 4_096
    private val metadataName = Regex("\"nativeCard\"\\s*:")
    private val countSyntax = Regex("0|[1-9][0-9]{0,18}")

    /** 同一次严格解析产生的载体与卡片快照，避免调用方重新宽松解析 URL 选项。 */
    class ParsedSource internal constructor(
        val rawSrc: String,
        val card: Card,
        val isFull: Boolean,
        val click: String?,
    )

    /** 当前排版任务私有的有界解析缓存；失败结果也缓存，不跨章节或设置快照共享。 */
    class ParseSession(private val parser: (String) -> ParsedSource? = ::parseSource) {
        private val entries = LinkedHashMap<String, ParsedSource?>()
        private var chars = 0

        @Synchronized
        fun parse(rawSrc: String): ParsedSource? {
            if (entries.containsKey(rawSrc)) return entries[rawSrc]
            val result = parser(rawSrc)
            if (rawSrc.length <= MAX_RAW_SIZE) {
                while (entries.isNotEmpty() && (entries.size >= 256 || chars + rawSrc.length > MAX_RAW_SIZE)) {
                    val oldest = entries.keys.first()
                    entries.remove(oldest)
                    chars -= oldest.length
                }
                entries[rawSrc] = result
                chars += rawSrc.length
            }
            return result
        }
    }

    /** 已校验的不可变卡片数据；链接仅作为数据保存，点击行为交由阅读页图片点击链路处理。 */
    sealed interface Card {
        val kind: String
    }

    data class Review(
        override val kind: String,
        val text: String,
        val paragraphId: String
    ) : Card

    data class Group(val name: String, val tips: String, val number: String, val actionUrl: String)

    data class AuthorSay(
        val authorName: String,
        val avatarUrl: String,
        val text: String,
        val groups: List<Group>,
        val replyCount: Long,
        val footer: String
    ) : Card {
        override val kind: String = "authorSay"
    }

    data class ChapterReview(
        val userName: String,
        val text: String,
        val createTime: String,
        val agreeAmount: Long,
        val avatarUrl: String = ""
    )

    data class ChapterSay(val totalCount: Long, val reviews: List<ChapterReview>) : Card {
        override val kind: String = "chapterSay"
    }

    /**
     * 判断输入是否可能携带元数据，而非判断元数据是否有效。损坏选项或超长输入也保守返回 true，
     * 防止被误判为旧式气泡；真正接受卡片前必须调用 [parse]。
     */
    fun hasMetadata(rawSrc: String): Boolean {
        if (rawSrc.length > MAX_RAW_SIZE) return true
        val start = optionsStart(rawSrc) ?: return false
        if (metadataName.find(rawSrc, start) != null) return true
        if (rawSrc.length - start > MAX_OPTIONS_SIZE) return true
        return try {
            // 严格 JSON 解析器会正确还原转义属性名（例如 native\\u0043ard）。
            readJson(rawSrc.substring(start)).asJsonObject.has("nativeCard")
        } catch (_: Exception) {
            // 损坏选项无法排除转义元数据键，保守禁止继续猜测旧式气泡。
            true
        }
    }

    /** 识别专用元数据载体；该前缀不要求存在生成图片或网络资源，也不代表元数据有效。 */
    fun isNativeSource(rawSrc: String): Boolean = rawSrc.startsWith("native://review,")

    /** 原生卡片无法整卡容纳时生成纯文字回退；元数据无效时返回 null。 */
    fun fallbackText(rawSrc: String): String? = parse(rawSrc)?.let(::fallbackText)

    /** 按阅读顺序拼接非空文字及群链接，供正文分页承接；头像不转为文字。 */
    fun fallbackText(card: Card): String = buildList {
        when (card) {
            is Review -> {
                add(if (card.kind == "godReview") "神评论" else "作家评论")
                add(card.text)
            }
            is AuthorSay -> {
                add(card.authorName)
                add(card.text)
                card.groups.forEach { group ->
                    add(group.name)
                    add(group.tips)
                    add(group.number)
                    add(group.actionUrl)
                }
                if (card.replyCount > 0) add("${card.replyCount}条回复")
                add(card.footer)
            }
            is ChapterSay -> {
                add("本章说 ${card.totalCount}条评论")
                card.reviews.forEach { review ->
                    add(review.userName)
                    add(review.text)
                    add(review.createTime)
                    add("${review.agreeAmount}赞")
                }
            }
        }
    }.filter { it.isNotBlank() }.joinToString("\n")

    /** 元数据缺失、版本不支持、格式损坏或超过限额时返回 null，不接受截断后的部分数据。 */
    fun parse(rawSrc: String): Card? = parseSource(rawSrc)?.card

    /** 严格校验载体和卡片数据，并一次提取排版及点击选项。 */
    fun parseSource(rawSrc: String): ParsedSource? {
        val prefix = "data:image/svg+xml"
        val legacy = rawSrc.startsWith(prefix, ignoreCase = true) &&
            rawSrc.getOrNull(prefix.length) in listOf(';', ',')
        if (rawSrc.length > MAX_RAW_SIZE || (!legacy && !isNativeSource(rawSrc))) return null
        return try {
            parseOptions(rawSrc)
        } catch (_: Exception) {
            null
        }
    }

    private fun parseOptions(rawSrc: String): ParsedSource? {
        val start = optionsStart(rawSrc) ?: return null
        require(rawSrc.length - start <= MAX_OPTIONS_SIZE)
        val options = readJson(rawSrc.substring(start)).asJsonObject
        val encoded = options.string("nativeCard", MAX_ENCODED_SIZE)
        require(encoded.isNotEmpty())
        val bytes = encoded.decodeBase64()?.toByteArray() ?: return null
        require(bytes.size <= MAX_DECODED_SIZE)
        val json = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes)).toString()
        val obj = readJson(json).asJsonObject
        require(obj.count("v") == 1L)
        val card = when (val kind = obj.string("kind", 32)) {
            "godReview", "authorReview" -> Review(
                kind, obj.string("text", MAX_TEXT_LENGTH), obj.string("paragraphId", 128)
            )
            "authorSay" -> AuthorSay(
                obj.string("authorName", MAX_LABEL_LENGTH),
                obj.string("avatarUrl", MAX_URL_LENGTH),
                obj.string("text", MAX_TEXT_LENGTH),
                obj.list("groups", 8).map {
                    val group = it.asJsonObject
                    Group(
                        group.string("name", MAX_LABEL_LENGTH),
                        group.string("tips", MAX_TEXT_LENGTH),
                        group.string("number", 128),
                        group.string("actionUrl", MAX_URL_LENGTH)
                    )
                },
                obj.count("replyCount"), obj.string("footer", MAX_TEXT_LENGTH)
            )
            "chapterSay" -> ChapterSay(
                obj.count("totalCount"),
                obj.list("reviews", 3).map {
                    val review = it.asJsonObject
                    ChapterReview(
                        review.string("userName", MAX_LABEL_LENGTH),
                        review.string("text", MAX_TEXT_LENGTH),
                        review.string("createTime", MAX_LABEL_LENGTH),
                        review.count("agreeAmount"),
                        review.optionalString("avatarUrl", MAX_URL_LENGTH)
                    )
                }
            )
            else -> null
        } ?: return null
        fun option(name: String): String? = options.get(name)?.takeIf {
            it.isJsonPrimitive && it.asJsonPrimitive.isString
        }?.asString
        return ParsedSource(rawSrc, card, option("style").equals("full", ignoreCase = true),
            option("pclick")?.takeIf { it.isNotBlank() } ?: option("click")?.takeIf { it.isNotBlank() })
    }

    // 线性扫描逗号后接 JSON 对象的选项边界，避免长空白串引起重复回溯。
    private fun optionsStart(rawSrc: String): Int? {
        var comma = rawSrc.indexOf(',')
        while (comma >= 0) {
            var start = comma + 1
            while (start < rawSrc.length && rawSrc[start].isWhitespace()) start++
            if (start < rawSrc.length && rawSrc[start] == '{') return start
            comma = rawSrc.indexOf(',', start)
        }
        return null
    }

    private fun JsonObject.string(name: String, limit: Int): String {
        val value = get(name)
        require(value?.isJsonPrimitive == true && value.asJsonPrimitive.isString)
        return value.asString.also {
            require(it.length <= limit)
            // 在交给 Android 排版前拒绝 JSON 转义产生的未配对 UTF-16 代理项。
            var index = 0
            while (index < it.length) {
                val char = it[index++]
                if (char.isHighSurrogate()) {
                    require(index < it.length && it[index++].isLowSurrogate())
                } else {
                    require(!char.isLowSurrogate())
                }
            }
        }
    }

    private fun JsonObject.optionalString(name: String, limit: Int): String =
        if (has(name)) string(name, limit) else ""

    private fun JsonObject.count(name: String): Long {
        val value = get(name)
        require(value?.isJsonPrimitive == true && value.asJsonPrimitive.isNumber)
        val number = value.asString
        require(number.matches(countSyntax))
        return number.toLong()
    }

    private fun JsonObject.list(name: String, max: Int): JsonArray {
        val value = get(name)
        require(value?.isJsonArray == true && value.asJsonArray.size() <= max)
        return value.asJsonArray
    }

    // 使用受限的严格读取器，并在下层显式拒绝重复键，避免通用解析吞掉重复字段。
    private fun readJson(json: String): JsonElement = JsonReader(StringReader(json)).use { reader ->
        reader.strictness = Strictness.STRICT
        val value = readValue(reader, 0)
        require(reader.peek() == JsonToken.END_DOCUMENT)
        value
    }

    /** 限制嵌套深度、容器容量及整数语法；任何节点不合规都使外层解析整体失败。 */
    private fun readValue(reader: JsonReader, depth: Int): JsonElement {
        require(depth <= 8)
        return when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JsonObject().apply {
                reader.beginObject()
                while (reader.hasNext()) {
                    require(size() < 64)
                    val name = reader.nextName()
                    require(name.length <= 128 && !has(name))
                    add(name, readValue(reader, depth + 1))
                }
                reader.endObject()
            }
            JsonToken.BEGIN_ARRAY -> JsonArray().apply {
                reader.beginArray()
                while (reader.hasNext()) {
                    require(size() < 32)
                    add(readValue(reader, depth + 1))
                }
                reader.endArray()
            }
            JsonToken.STRING -> JsonPrimitive(reader.nextString())
            JsonToken.NUMBER -> {
                val number = reader.nextString()
                require(number.matches(countSyntax))
                JsonPrimitive(number.toLong())
            }
            JsonToken.BOOLEAN -> JsonPrimitive(reader.nextBoolean())
            JsonToken.NULL -> { reader.nextNull(); JsonNull.INSTANCE }
            else -> error("Invalid JSON")
        }
    }
}
