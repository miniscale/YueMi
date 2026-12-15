package io.legado.app.ui.book.read.paragraphReview

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.legado.app.domain.model.ParagraphReviewBadge
import io.legado.app.domain.model.ParagraphReviewItem

/** 收藏达到数量、体积或字段上限；调用层据此与普通磁盘写入失败区分提示。 */
internal class ReviewFavoriteLimitException(message: String) : IllegalArgumentException(message)

/** 收藏文件的容量边界；超出边界的更新整体拒绝，不用静默截断换取“保存成功”。 */
internal object ReviewFavoriteLimits {
    // 单个协议页面载荷可达 2M 字符；16MiB 收藏文件足以容纳其 UTF-8 编码及额外定位字段。
    const val MAX_FAVORITES = 1_000
    const val MAX_SERIALIZED_BYTES = 16 * 1024 * 1024
    const val MAX_KEY_CHARS = 128
    const val MAX_TEXT_CHARS = 32_000
    const val MAX_ID_CHARS = MAX_TEXT_CHARS
    const val MAX_URL_CHARS = 8_192
    const val MAX_NAME_CHARS = MAX_TEXT_CHARS
    const val MAX_QUOTE_CHARS = MAX_TEXT_CHARS
    const val MAX_CONTENT_CHARS = MAX_TEXT_CHARS
    const val MAX_META_CHARS = MAX_TEXT_CHARS
    const val MAX_TAG_COUNT = 20
    const val MAX_TAG_CHARS = 100
    const val MAX_BADGE_COUNT = 32
    const val MAX_BADGE_DESCRIPTION_CHARS = MAX_TEXT_CHARS
}

/**
 * 收藏快照的纯 JSON 编解码器。
 *
 * 手写逐字段读写，避免 Gson 反射绕过 Kotlin 非空约束；读取时忽略每条收藏里的 replies，
 * 让历史坏数据或直接构造的对象都不会把嵌套回复带入收藏列表。
 */
internal object ReviewFavoriteCodec {
    private const val VERSION = 1

    fun encode(favorites: List<ReviewFavorite>): String {
        val unique = LinkedHashMap<String, ReviewFavorite>().apply {
            favorites.forEach { put(it.key, it) }
        }.values.toList()
        if (unique.size > ReviewFavoriteLimits.MAX_FAVORITES) {
            throw ReviewFavoriteLimitException("收藏数量超过上限")
        }
        val entries = JsonArray()
        for (favorite in unique) {
            if (!isValid(favorite)) throw ReviewFavoriteLimitException("收藏快照字段无效或超过长度上限")
            entries.add(encodeFavorite(favorite))
        }
        val raw = JsonObject().apply {
            addProperty("version", VERSION)
            add("favorites", entries)
        }.toString()
        if (raw.length > ReviewFavoriteLimits.MAX_SERIALIZED_BYTES ||
            raw.toByteArray(Charsets.UTF_8).size > ReviewFavoriteLimits.MAX_SERIALIZED_BYTES
        ) {
            throw ReviewFavoriteLimitException("收藏数据超过大小上限")
        }
        return raw
    }

    /** 损坏、版本不兼容或超限的整份数据返回空列表；单条坏记录跳过，重复主键后写覆盖先写。 */
    fun decode(raw: String?): List<ReviewFavorite> {
        if (raw.isNullOrBlank() || raw.length > ReviewFavoriteLimits.MAX_SERIALIZED_BYTES) return emptyList()
        val rootElement = try {
            JsonParser.parseString(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        if (!rootElement.isJsonObject) return emptyList()
        val root = rootElement.asJsonObject
        if (root.requiredInt("version") != VERSION) return emptyList()
        val entries = root.requiredArray("favorites") ?: return emptyList()
        val unique = LinkedHashMap<String, ReviewFavorite>()
        for (entry in entries) {
            if (!entry.isJsonObject) continue
            val favorite = try {
                decodeFavorite(entry.asJsonObject)
            } catch (_: RuntimeException) {
                null
            } ?: continue
            unique[favorite.key] = favorite
            if (unique.size >= ReviewFavoriteLimits.MAX_FAVORITES) break
        }
        return unique.values.toList()
    }

    private fun encodeFavorite(favorite: ReviewFavorite) = JsonObject().apply {
        addProperty("key", favorite.key)
        addProperty("sourceUrl", favorite.sourceUrl)
        addProperty("bookUrl", favorite.bookUrl)
        addProperty("bookName", favorite.bookName)
        addProperty("chapterUrl", favorite.chapterUrl)
        addProperty("chapterIndex", favorite.chapterIndex)
        addProperty("chapterName", favorite.chapterName)
        addProperty("paragraphId", favorite.paragraphId)
        addNullableString("rootId", favorite.rootId)
        addProperty("quote", favorite.quote)
        add("item", encodeItem(favorite.item))
        addProperty("savedAt", favorite.savedAt)
    }

    private fun encodeItem(item: ParagraphReviewItem) = JsonObject().apply {
        addProperty("id", item.id)
        addProperty("userId", item.userId)
        addProperty("userName", item.userName)
        addNullableString("avatar", item.avatar)
        addProperty("content", item.content)
        addNullableString("imageUrl", item.imageUrl)
        addNullableString("audioUrl", item.audioUrl)
        addProperty("audioSeconds", item.audioSeconds)
        addProperty("likes", item.likes)
        addProperty("replyCount", item.replyCount)
        addProperty("createdAt", item.createdAt)
        addProperty("location", item.location)
        add("badges", JsonArray().apply { item.badges.forEach { add(it) } })
        // 回复正文不落盘；replyCount 仍保留，列表无需递归复制整棵评论树。
        add("replies", JsonArray())
        addNullableString("avatarFrame", item.avatarFrame)
        add("badgeDetails", JsonArray().apply {
            item.badgeDetails.forEach { badge ->
                add(JsonObject().apply {
                    addProperty("name", badge.name)
                    addNullableString("imageUrl", badge.imageUrl)
                    addProperty("description", badge.description)
                    addProperty("highlighted", badge.highlighted)
                })
            }
        })
        if (item.floor == null) add("floor", JsonNull.INSTANCE) else addProperty("floor", item.floor)
        addProperty("isGod", item.isGod)
        addProperty("authorLiked", item.authorLiked)
        addProperty("authorName", item.authorName)
        addProperty("replyToName", item.replyToName)
        addProperty("replyToId", item.replyToId)
    }

    private fun JsonObject.addNullableString(name: String, value: String?) {
        if (value == null) add(name, JsonNull.INSTANCE) else addProperty(name, value)
    }

    private fun decodeFavorite(obj: JsonObject): ReviewFavorite? {
        val key = obj.requiredString("key") ?: return null
        val sourceUrl = obj.requiredString("sourceUrl") ?: return null
        val bookUrl = obj.requiredString("bookUrl") ?: return null
        val bookName = obj.requiredString("bookName") ?: return null
        val chapterUrl = obj.requiredString("chapterUrl") ?: return null
        val chapterIndex = obj.requiredInt("chapterIndex") ?: return null
        val chapterName = obj.requiredString("chapterName") ?: return null
        val paragraphId = obj.requiredString("paragraphId") ?: return null
        val rootIdField = obj.optionalString("rootId") ?: return null
        val rootId = normalizeFavoriteRootId(rootIdField.value)
        val quote = obj.requiredString("quote") ?: return null
        val item = obj.get("item")?.takeIf { it.isJsonObject }?.asJsonObject?.let(::decodeItem) ?: return null
        val savedAt = obj.requiredLong("savedAt") ?: return null
        val favorite = ReviewFavorite(
            key = key,
            sourceUrl = sourceUrl,
            bookUrl = bookUrl,
            bookName = bookName,
            chapterUrl = chapterUrl,
            chapterIndex = chapterIndex,
            chapterName = chapterName,
            paragraphId = paragraphId,
            quote = quote,
            item = item,
            savedAt = savedAt,
            rootId = rootId,
        )
        return favorite.takeIf(::isValid)
    }

    private fun decodeItem(obj: JsonObject): ParagraphReviewItem? {
        val id = obj.requiredString("id") ?: return null
        val userId = obj.requiredString("userId") ?: return null
        val userName = obj.requiredString("userName") ?: return null
        val avatar = obj.optionalString("avatar") ?: return null
        val content = obj.requiredString("content") ?: return null
        val imageUrl = obj.optionalString("imageUrl") ?: return null
        val audioUrl = obj.optionalString("audioUrl") ?: return null
        val audioSeconds = obj.requiredInt("audioSeconds") ?: return null
        val likes = obj.requiredLong("likes") ?: return null
        val replyCount = obj.requiredInt("replyCount") ?: return null
        val createdAt = obj.requiredString("createdAt") ?: return null
        val location = obj.requiredString("location") ?: return null
        val badgesElement = obj.requiredArray("badges") ?: return null
        val badges = ArrayList<String>(badgesElement.size())
        for (element in badgesElement) {
            if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
            badges += element.asString
        }
        val avatarFrame = obj.optionalString("avatarFrame") ?: return null
        val detailsElement = obj.requiredArray("badgeDetails") ?: return null
        val badgeDetails = ArrayList<ParagraphReviewBadge>(detailsElement.size())
        for (element in detailsElement) {
            if (!element.isJsonObject) return null
            val badge = element.asJsonObject
            val name = badge.requiredString("name") ?: return null
            val imageUrlValue = badge.optionalString("imageUrl") ?: return null
            val description = badge.requiredString("description") ?: return null
            val highlighted = badge.requiredBoolean("highlighted") ?: return null
            badgeDetails += ParagraphReviewBadge(name, imageUrlValue.value, description, highlighted)
        }
        val floor = obj.optionalLong("floor") ?: return null
        val isGod = obj.requiredBoolean("isGod") ?: return null
        val authorLiked = obj.requiredBoolean("authorLiked") ?: return null
        val authorName = obj.requiredString("authorName") ?: return null
        val replyToName = obj.requiredString("replyToName") ?: return null
        val replyToId = obj.requiredString("replyToId") ?: return null
        return ParagraphReviewItem(
            id = id,
            userId = userId,
            userName = userName,
            avatar = avatar.value,
            content = content,
            imageUrl = imageUrl.value,
            audioUrl = audioUrl.value,
            audioSeconds = audioSeconds,
            likes = likes,
            replyCount = replyCount,
            createdAt = createdAt,
            location = location,
            badges = badges,
            replies = emptyList(),
            avatarFrame = avatarFrame.value,
            badgeDetails = badgeDetails,
            floor = floor.value,
            isGod = isGod,
            authorLiked = authorLiked,
            authorName = authorName,
            replyToName = replyToName,
            replyToId = replyToId,
        )
    }

    private fun isValid(favorite: ReviewFavorite): Boolean {
        val item = favorite.item
        return favorite.key.isNotBlank() && favorite.key.length <= ReviewFavoriteLimits.MAX_KEY_CHARS &&
            favorite.sourceUrl.isNotBlank() && favorite.sourceUrl.length <= ReviewFavoriteLimits.MAX_URL_CHARS &&
            favorite.bookUrl.isNotBlank() && favorite.bookUrl.length <= ReviewFavoriteLimits.MAX_URL_CHARS &&
            favorite.chapterUrl.isNotBlank() && favorite.chapterUrl.length <= ReviewFavoriteLimits.MAX_URL_CHARS &&
            favorite.paragraphId.isNotBlank() && favorite.paragraphId.length <= ReviewFavoriteLimits.MAX_ID_CHARS &&
            (favorite.rootId == null ||
                favorite.rootId.isNotBlank() && favorite.rootId.length <= ReviewFavoriteLimits.MAX_ID_CHARS) &&
            favorite.bookName.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            favorite.chapterName.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            favorite.chapterIndex >= 0 && favorite.savedAt >= 0 &&
            favorite.quote.length <= ReviewFavoriteLimits.MAX_QUOTE_CHARS &&
            item.id.isNotBlank() && item.id.length <= ReviewFavoriteLimits.MAX_ID_CHARS &&
            item.userId.length <= ReviewFavoriteLimits.MAX_ID_CHARS &&
            item.userName.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            item.content.length <= ReviewFavoriteLimits.MAX_CONTENT_CHARS &&
            item.audioSeconds >= 0 && item.likes >= 0 && item.replyCount >= 0 &&
            item.createdAt.length <= ReviewFavoriteLimits.MAX_META_CHARS &&
            item.location.length <= ReviewFavoriteLimits.MAX_META_CHARS &&
            item.badges.size <= ReviewFavoriteLimits.MAX_TAG_COUNT &&
            item.badges.all { it.length <= ReviewFavoriteLimits.MAX_TAG_CHARS } &&
            item.badgeDetails.size <= ReviewFavoriteLimits.MAX_BADGE_COUNT &&
            item.badgeDetails.all(::isValidBadge) &&
            (item.floor == null || item.floor >= 0) &&
            item.authorName.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            item.replyToName.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            item.replyToId.length <= ReviewFavoriteLimits.MAX_ID_CHARS &&
            listOf(item.avatar, item.imageUrl, item.audioUrl, item.avatarFrame).all { value ->
                value == null || value.length <= ReviewFavoriteLimits.MAX_URL_CHARS
            }
    }

    private fun isValidBadge(badge: ParagraphReviewBadge): Boolean =
        badge.name.length <= ReviewFavoriteLimits.MAX_NAME_CHARS &&
            badge.description.length <= ReviewFavoriteLimits.MAX_BADGE_DESCRIPTION_CHARS &&
            (badge.imageUrl == null || badge.imageUrl.length <= ReviewFavoriteLimits.MAX_URL_CHARS)

    private fun JsonObject.requiredString(name: String): String? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        return element.asString
    }

    private fun JsonObject.optionalString(name: String): FieldValue<String?>? {
        val element = get(name) ?: return FieldValue(null)
        if (element.isJsonNull) return FieldValue(null)
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) return null
        return FieldValue(element.asString)
    }

    private fun JsonObject.requiredInt(name: String): Int? {
        val primitive = numericPrimitive(name) ?: return null
        return primitive.asString.toIntOrNull()
    }

    private fun JsonObject.requiredLong(name: String): Long? {
        val primitive = numericPrimitive(name) ?: return null
        return primitive.asString.toLongOrNull()
    }

    private fun JsonObject.optionalLong(name: String): FieldValue<Long?>? {
        val element = get(name) ?: return FieldValue(null)
        if (element.isJsonNull) return FieldValue(null)
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) return null
        val value = element.asString.toLongOrNull() ?: return null
        return FieldValue(value)
    }

    private fun JsonObject.numericPrimitive(name: String) =
        get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asJsonPrimitive

    private fun JsonObject.requiredBoolean(name: String): Boolean? {
        val element = get(name) ?: return null
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isBoolean) return null
        return element.asBoolean
    }

    private fun JsonObject.requiredArray(name: String): JsonArray? {
        val element: JsonElement = get(name) ?: return null
        if (!element.isJsonArray) return null
        return element.asJsonArray
    }

    private data class FieldValue<T>(val value: T)
}
