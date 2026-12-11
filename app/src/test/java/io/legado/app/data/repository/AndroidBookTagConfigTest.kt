package io.legado.app.data.repository

import android.content.Context
import android.content.SharedPreferences
import io.legado.app.constant.PreferKey
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBookTagConfigTest {
    private val context = mockk<Context>()
    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val preferences = mockk<SharedPreferences>()

    private fun config(commit: Boolean): AndroidBookTagConfig {
        every { preferences.edit() } returns editor
        every { editor.putString(any(), any()) } returns editor
        every { editor.remove(any()) } returns editor
        every { editor.commit() } returns commit
        return AndroidBookTagConfig(context, preferences)
    }

    @Test
    fun `failed synchronous preference commit is observable`() {
        val config = config(commit = false)
        val failure = runCatching { config.groupTags = mapOf(1L to listOf("A")) }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        verify(exactly = 1) { editor.commit() }
    }

    @Test
    fun `recovery restores raw tag preference bytes without normalization`() {
        val config = config(commit = true)
        val rawTags = " { \"1\": [\" A \" ] } "
        val rawHidden = "{\"1\":[\"a\"]}"
        every { preferences.getString(PreferKey.bookshelfGroupTags, null) } returns rawTags
        every { preferences.getString(PreferKey.bookshelfHiddenTags, null) } returns rawHidden
        every { preferences.all } returns emptyMap()
        every { preferences.getStringSet(PreferKey.smartTagsDisabledRules, null) } returns null

        config.recoveryAction().invoke()

        verify { editor.putString(PreferKey.bookshelfGroupTags, rawTags) }
        verify { editor.putString(PreferKey.bookshelfHiddenTags, rawHidden) }
        verify(exactly = 1) { editor.commit() }
    }
}
