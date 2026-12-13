package io.legado.app.model

import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewContext
import io.legado.app.domain.model.ParagraphReviewItem
import io.legado.app.domain.model.ParagraphReviewPage
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI

/**
 * 段评桥接的受限协议。标记必须主动声明能力；旧标题气泡仅允许进入书源能力门禁。
 *
 * 协议与书源分开校验，未知版本、错页和缺失列表均视为不支持，交还旧页面处理。
 * 媒体只能使用不带用户凭据的 HTTP(S) 地址，避免传递 file/content/javascript URI。
 */
object ParagraphReviewProtocol {
    const val MARKER = "qidian-paragraph-v1"
    private const val MAX_PAYLOAD = 2_000_000
    private const val MAX_ITEMS = 200
    private const val MAX_BADGE_DETAILS = 32
    private const val MAX_TEXT = 32_000
    private val identifier = Regex("[0-9]{1,24}")
    private val markerPrefixes = listOf("dp:", "bubble:", "data:image/svg+xml;base64,", "native://review,")
    private val legacyTitlePrefixes = listOf("dp:", "bubble:", "data:image/svg+xml;base64,")
    private val legacyTitleClickPattern = Regex("""\s*showBrowser\s*\(\s*-1\s*\)\s*;?\s*""")

    /** 仅返回显式声明本协议且段落标识有效的标记，普通旧式点击脚本不构成授权。 */
    fun parseMarker(src: String): String? = runCatching {
        readerOptions(src)?.explicitParagraphId()
    }.getOrNull()

    /** 旧标题气泡独立保存在章节表中，允许它先进入能力门禁；不据此直接批准原生页面。 */
    fun readerParagraphId(src: String): String? = runCatching {
        readerOptions(src)?.readerParagraphId(src)
    }.getOrNull()

    internal class ReaderAction(val paragraphId: String, val click: String)

    /** 段号与动作取自同一份选项，避免在点击路径反复扫描大图、解析整份卡片 JSON。 */
    internal fun readerAction(src: String, click: String?): ReaderAction? = runCatching {
        val options = readerOptions(src) ?: return null
        val paragraphId = options.readerParagraphId(src) ?: return null
        ReaderAction(paragraphId, click?.takeIf(String::isNotBlank) ?: options.imageClick())
    }.getOrNull()

    private fun JsonObject.imageClick() = text("pclick").ifBlank { text("click") }

    private fun JsonObject.explicitParagraphId(): String? =
        if (text("nativeReview") == MARKER) text("paragraphId").takeIf(::isParagraphId) else null

    private fun JsonObject.readerParagraphId(src: String): String? {
        if (has("nativeReview") || has("paragraphId")) return explicitParagraphId()
        // 无标记时仅允许自身带固定动作的本地标题气泡，外部传入的点击动作不能替它补授权。
        if (legacyTitlePrefixes.none(src::startsWith)) return null
        return "-1".takeIf { legacyTitleClickPattern.matches(imageClick()) }
    }

    private fun readerOptions(src: String): JsonObject? {
        if (src.length > MAX_PAYLOAD) return null
        // 从第一个选项分隔符切开图片与 JSON，避免误用 click 字符串内部的分隔符。
        val start = src.indexOf(",{")
        if (start < 0) return null
        if (markerPrefixes.none(src::startsWith) && safeMediaUrl(src.substring(0, start)) == null) return null
        return objectFrom(src.substring(start + 1))
    }

    /** 校验版本、书籍和章节数字标识及段落标识；解析失败返回 null，交由调用者回退。 */
    fun parseContext(json: String): ParagraphReviewContext? = runCatching {
        val root = objectFrom(json)
        if (root.count("version") != 1L) return null
        val book = root.text("bookId")
        val chapter = root.text("chapterId")
        val paragraph = root.text("paragraphId")
        if (!identifier.matches(book) || !identifier.matches(chapter) || !isParagraphId(paragraph)) return null
        ParagraphReviewContext(book, chapter, paragraph)
    }.getOrNull()

    /**
     * [expectedPage] 从 0 开始，必须与响应页码一致，避免把首页重复追加为下一页。
     * 列表与 hasMore 必填，同页按评论 id 去重；格式错误抛出异常，由上层决定展示错误或回退。
     * 空列表仅在有非空页指纹时保留 hasMore，供上层继续验证游标是否前进。
     */
    fun parsePage(json: String, expectedPage: Int): ParagraphReviewPage {
        require(expectedPage >= 0)
        val root = objectFrom(json)
        require(root.count("version") == 1L) { "Unsupported paragraph review protocol" }
        require(root.count("page") == expectedPage.toLong()) { "Unexpected paragraph review page" }
        val entries = root.get("items")
        require(entries != null && entries.isJsonArray && entries.asJsonArray.size() <= MAX_ITEMS) {
            "Missing paragraph review items"
        }
        val more = root.get("hasMore")
        require(more != null && more.isJsonPrimitive && more.asJsonPrimitive.isBoolean) {
            "Missing paragraph review pagination"
        }
        val items = entries.asJsonArray.map { parseItem(it, true) }.distinctBy { it.id }.toList()
        // 本地媒体筛选可能清空整页；原始页指纹仍可证明游标推进，由 VM 检查是否重复。
        val pageKey = root.text("pageKey").ifBlank { items.joinToString(",") { it.id } }
        return ParagraphReviewPage(
            items = items,
            page = expectedPage,
            hasMore = more.asBoolean && (items.isNotEmpty() || pageKey.isNotBlank()),
            pageKey = pageKey,
            quote = root.text("quote"),
            total = root.count("total"),
            audioCount = root.count("audioCount"),
            imageCount = root.count("imageCount"),
        )
    }

    /** 只展开一级回复，防止嵌套无限递归；不安全的媒体 URL 置空，保留其余评论内容。 */
    private fun parseItem(element: JsonElement, includeReplies: Boolean): ParagraphReviewItem {
        require(element.isJsonObject) { "Invalid paragraph review item" }
        val item = element.asJsonObject
        val id = item.text("id")
        require(id.isNotBlank() && id.length <= 128) { "Missing paragraph review id" }
        val replies = item.get("replies")
        require(replies == null || replies.isJsonNull || replies.isJsonArray) { "Invalid review replies" }
        require(replies == null || !replies.isJsonArray || replies.asJsonArray.size() <= MAX_ITEMS)
        val badges = item.get("badges")
        require(badges == null || badges.isJsonNull || badges.isJsonArray) { "Invalid review badges" }
        val details = item.get("badgeDetails")
        require(details == null || details.isJsonNull || details.isJsonArray) { "Invalid review badge details" }
        require(details == null || !details.isJsonArray || details.asJsonArray.size() <= MAX_BADGE_DETAILS) {
            "Too many review badge details"
        }
        return ParagraphReviewItem(
            id = id,
            userId = item.text("userId"),
            userName = item.text("userName"),
            avatar = safeMediaUrl(item.text("avatar")),
            content = item.text("content"),
            imageUrl = safeMediaUrl(item.text("imageUrl")),
            audioUrl = safeMediaUrl(item.text("audioUrl")),
            audioSeconds = (item.count("audioSeconds") ?: 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            likes = item.count("likes") ?: 0,
            replyCount = (item.count("replyCount") ?: 0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            createdAt = item.text("createdAt"),
            location = item.text("location"),
            badges = if (badges?.isJsonArray == true) badges.asJsonArray.take(20).mapNotNull {
                it.takeIf { value -> value.isJsonPrimitive && value.asJsonPrimitive.isString }?.asString?.take(100)
            }.toList() else emptyList(),
            replies = if (includeReplies && replies?.isJsonArray == true) {
                replies.asJsonArray.map { parseItem(it, false) }.distinctBy { it.id }.toList()
            } else emptyList(),
            avatarFrame = safeMediaUrl(item.text("avatarFrame")),
            badgeDetails = if (details?.isJsonArray == true) {
                details.asJsonArray.map(::parseBadge).toList()
            } else emptyList(),
            floor = item.positiveFloor(),
            isGod = item.flag("isGod"),
            authorLiked = item.flag("authorLiked"),
            authorName = item.text("authorName"),
            replyToName = item.text("replyToName"),
            replyToId = item.text("replyToId"),
        )
    }

    private fun parseBadge(element: JsonElement): ParagraphReviewBadge {
        require(element.isJsonObject) { "Invalid review badge detail" }
        val badge = element.asJsonObject
        return ParagraphReviewBadge(
            name = badge.text("name"),
            imageUrl = safeMediaUrl(badge.text("imageUrl")),
            description = badge.text("description"),
            highlighted = badge.flag("highlighted"),
        )
    }

    private fun JsonObject.positiveFloor(): Long? {
        val value = get("floor") ?: return null
        if (!value.isJsonPrimitive || value.asJsonPrimitive.isBoolean) return null
        return value.asString.toLongOrNull()?.takeIf { it > 0 }
    }

    private fun JsonObject.flag(key: String): Boolean {
        val value = get(key) ?: return false
        if (value.isJsonNull) return false
        require(value.isJsonPrimitive && value.asJsonPrimitive.isBoolean) { "Invalid review flag: $key" }
        return value.asBoolean
    }

    private fun objectFrom(json: String): JsonObject {
        require(json.length <= MAX_PAYLOAD) { "Paragraph review payload too large" }
        val parsed = try {
            JsonParser.parseString(json)
        } catch (error: RuntimeException) {
            throw IllegalArgumentException("Invalid paragraph review JSON", error)
        }
        require(parsed.isJsonObject) { "Expected paragraph review object" }
        return parsed.asJsonObject
    }

    // 保留协议约定的 -10、-1、0 哨兵；其余标识须为至多 24 位且不全为零的数字串。
    private fun isParagraphId(value: String): Boolean = value == "-10" || value == "-1" || value == "0" ||
        (identifier.matches(value) && value.any { it != '0' })

    private fun JsonObject.text(key: String): String {
        val value = get(key) ?: return ""
        if (value.isJsonNull) return ""
        require(value.isJsonPrimitive && !value.asJsonPrimitive.isBoolean) { "Invalid review field: $key" }
        val text = value.asString
        require(text.length <= MAX_TEXT) { "Review field too large: $key" }
        return text
    }

    private fun JsonObject.count(key: String): Long? {
        val value = get(key) ?: return null
        if (value.isJsonNull) return null
        require(value.isJsonPrimitive && !value.asJsonPrimitive.isBoolean) { "Invalid review count: $key" }
        val count = value.asString.toLongOrNull()
        require(count != null && count >= 0) { "Invalid review count: $key" }
        return count
    }

    /** 仅允许带主机且不含 userInfo、控制字符的 HTTP(S) 媒体地址，不执行或加载资源。 */
    private fun safeMediaUrl(value: String): String? = runCatching {
        if (value.isBlank() || value.length > 8_192 || value.any { it.isISOControl() }) return null
        val uri = URI(value)
        value.takeIf {
            (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
                !uri.host.isNullOrBlank() && uri.rawUserInfo == null
        }
    }.getOrNull()
}
