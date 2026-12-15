package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okio.ByteString.Companion.encodeUtf8

/** 全局关键词与每个书源的用户列表分键保存。每个面板在 IO 线程串行使用同一个实例。 */
internal class ReviewBlockStore(context: Context, sourceUrl: String) {
    private val preferences = context.getSharedPreferences("paragraph_review_blocks", Context.MODE_PRIVATE)
    private val usersKey = "users_" + sourceUrl.encodeUtf8().sha256().hex()
    private var previous: ReviewBlockRules? = null

    fun load(): ReviewBlockRules {
        val names = JsonParser.parseString(preferences.getString(usersKey, "{}") ?: "{}").asJsonObject
        val users = buildMap {
            for ((id, value) in names.entrySet()) reviewBlockUserId(id)?.let { put(it, value.asString) }
        }
        val keywords = reviewBlockKeywords(preferences.getStringSet("keywords", emptySet()).orEmpty())
        return ReviewBlockRules(keywords, users).also { previous = it }
    }

    /** 只写用户动过的部分，避免在另一书源编辑用户时覆写已更新的全局关键词。 */
    fun save(rules: ReviewBlockRules) {
        val edit = preferences.edit()
        if (rules.keywords != previous?.keywords) edit.putStringSet("keywords", reviewBlockKeywords(rules.keywords))
        if (rules.users != previous?.users) {
            val names = JsonObject()
            rules.users.forEach { (id, name) -> reviewBlockUserId(id)?.let { names.addProperty(it, name) } }
            edit.putString(usersKey, names.toString())
        }
        check(edit.commit())
        previous = rules
    }
}
