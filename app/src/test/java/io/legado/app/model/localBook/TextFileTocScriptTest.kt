package io.legado.app.model.localBook

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.script.ScriptException
import io.legado.app.constant.AppLog
import io.legado.app.constant.PreferKey
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.TxtTocRuleDao
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.TxtTocRule
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx

class TextFileTocScriptTest {
    private val book = Book(bookUrl = "toc-script.txt", charset = "UTF-8")
    private val pattern = "^第\\d+章.*$"
    private val dao = mockk<TxtTocRuleDao>()
    // 自动选规则只统计相距超过 1000 字符的后续标题。
    private val text = "第1章 甲\n${"正文".repeat(510)}\n第2章 乙\n结尾"

    @Before
    fun setUp() {
        val context = mockk<Context>(relaxed = true)
        val prefs = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt", "io.legado.app.data.AppDatabaseKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns prefs
        every { prefs.getBoolean(any(), any()) } answers { secondArg() }
        every { prefs.getBoolean(PreferKey.tocCountWords, any()) } returns false
        every { prefs.getString(any(), any()) } answers { secondArg() }
        every { prefs.getInt(any(), any()) } answers { secondArg() }
        mockkObject(LocalBook, AppLog)
        val db = mockk<AppDatabase>()
        every { appDb } returns db
        every { db.txtTocRuleDao } returns dao
        every { dao.count } answers { dao.enabled.size }
        every { LocalBook.getBookInputStream(book) } answers { text.byteInputStream() }
        every { AppLog.put(any(), any(), any(), any(), any()) } returns Unit
    }

    @After
    fun tearDown() {
        unmockkObject(LocalBook, AppLog)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt", "io.legado.app.data.AppDatabaseKt")
    }

    @Test
    fun `自动识别和再次打开均执行带前缀的脚本并保留原规则`() {
        val script = "@js:\n(function(){ return index + '-' + result.slice(-1) })()"
        every { dao.enabled } returns listOf(TxtTocRule(rule = pattern, replacement = script))

        repeat(2) {
            val parser = TextFile(book)
            val chapters = parser.getChapterList()
            assertEquals(listOf("1-甲", "2-乙"), chapters.map { it.title })
            assertTrue(parser.getContent(chapters.last()).endsWith("结尾"))
            assertEquals(pattern + TextFile.spaceChars + script, book.tocUrl)
        }
    }

    @Test
    fun `单书规则兼容大小写和换行且保留脚本中的标记`() {
        val body = "result.slice(-1) + '@js:'"
        for (script in listOf(body, " \n@JS: $body ", " <Js>\n$body\n</jS> ")) {
            book.tocUrl = pattern + TextFile.spaceChars + script
            assertEquals(listOf("甲@js:", "乙@js:"), TextFile(book).getChapterList().map { it.title })
        }
    }

    @Test
    fun `无脚本和空标记沿用原标题`() {
        for (suffix in listOf("", "@js:  ", "<js>\n</js>")) {
            book.tocUrl = if (suffix.isEmpty()) pattern else pattern + TextFile.spaceChars + suffix
            assertEquals(listOf("第1章 甲", "第2章 乙"), TextFile(book).getChapterList().map { it.title })
        }
    }

    @Test
    fun `自动识别跳过报错规则并记录错误且不污染后续规则的卷名`() {
        val bad = TxtTocRule(
            name = "坏规则",
            rule = pattern,
            replacement = "java.putVolume('错卷'); throw Error('失败')",
        )
        val good = TxtTocRule(rule = pattern, replacement = "lastVolumeTitle ? '' : result")
        every { dao.enabled } returns listOf(bad, good)

        assertEquals(listOf("第1章 甲", "第2章 乙"), TextFile(book).getChapterList().map { it.title })
        assertEquals(pattern + TextFile.spaceChars + good.replacement, book.tocUrl)
        verify(exactly = 1) {
            AppLog.put(match<String> { it.contains("坏规则") }, any<ScriptException>())
        }
    }

    @Test
    fun `已指定的错误脚本仍报告异常`() {
        book.tocUrl = pattern + TextFile.spaceChars + "@js:throw Error('目录测试错误')"
        val error = assertThrows(ScriptException::class.java) { TextFile(book).getChapterList() }
        assertTrue(error.message.contains("Error: 目录测试错误"))
    }
}
