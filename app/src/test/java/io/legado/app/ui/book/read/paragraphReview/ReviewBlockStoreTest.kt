package io.legado.app.ui.book.read.paragraphReview

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class ReviewBlockStoreTest {
    private val context = mockk<Context>()
    private val values = mutableMapOf<String, Any>()

    init {
        val prefs = mockk<SharedPreferences>()
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { context.getSharedPreferences(any(), Context.MODE_PRIVATE) } returns prefs
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg()] as? String ?: secondArg() }
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String>()
            editor
        }
        every { prefs.getStringSet(any(), any()) } answers {
            (values[firstArg()] as? Set<*>)?.filterIsInstance<String>()?.toMutableSet() ?: secondArg()
        }
        every { editor.putStringSet(any(), any()) } answers {
            values[firstArg()] = secondArg<Set<String>>().toSet()
            editor
        }
        every { editor.commit() } returns true
    }

    @Test fun `user edits in another source retain global keywords and local names`() {
        val a = ReviewBlockStore(context, "a")
        val b = ReviewBlockStore(context, "b")
        val previous = b.load()
        val rules = ReviewBlockRules(setOf("词"), mapOf("42" to "甲\n\"乙"))
        a.save(rules)
        b.save(previous.copy(users = mapOf("42" to "丙")))
        assertEquals(rules, ReviewBlockStore(context, "a").load())
        assertEquals(rules.copy(users = mapOf("42" to "丙")), b.load())
        b.save(ReviewBlockRules())
        assertEquals(rules.copy(keywords = emptySet()), a.load())
        assertEquals(ReviewBlockRules(), b.load())
    }

    @Test fun `discard invalid ids and normalize saved keywords`() {
        val store = ReviewBlockStore(context, "a")
        store.save(ReviewBlockRules(setOf(" abc ", "ABC", ""), mapOf("0" to "匿名", " id " to "作者")))
        assertEquals(ReviewBlockRules(setOf("abc"), mapOf("id" to "作者")), store.load())
    }
}
