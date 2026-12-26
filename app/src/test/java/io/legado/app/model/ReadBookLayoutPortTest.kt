package io.legado.app.model

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.jeremyliao.liveeventbus.LiveEventBus
import com.jeremyliao.liveeventbus.core.Observable
import io.legado.app.MainDispatcherRule
import io.legado.app.constant.EventBus
import io.legado.app.data.entities.Book
import io.legado.app.di.provideReadingLayout
import io.legado.app.help.config.AppConfig
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.provider.DefaultReadingLayoutPort
import io.mockk.*
import splitties.init.appCtx
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** 用排版替身固定会话的失效顺序，测试不初始化真实排版画笔。 */
class ReadBookLayoutPortTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule(kotlinx.coroutines.test.StandardTestDispatcher())
    private val port = mockk<ReadingLayoutPort>()
    private val events = mockk<Observable<ArrayList<Int>>>(relaxed = true)
    private val previous = mockk<TextChapter>(relaxed = true)
    private val current = mockk<TextChapter>(relaxed = true)
    private val next = mockk<TextChapter>(relaxed = true)
    private val appContext = mockk<Context>(relaxed = true)
    private val preferences = mockk<SharedPreferences>(relaxed = true)
    private lateinit var original: ReadingLayoutPort

    @Before fun setUp() {
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns appContext
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(appContext) } returns preferences
        original = ReadBook.chapterLayout
        ReadBook.chapterLayout = port
        ReadBook.book = Book(bookUrl = "layout-test").apply { readConfig = Book.ReadConfig(pageAnim = 0) }
        ReadBook.prevTextChapter = previous
        ReadBook.curTextChapter = current
        ReadBook.nextTextChapter = next
        mockkStatic(LiveEventBus::class)
        every { LiveEventBus.get<ArrayList<Int>>(EventBus.UP_CONFIG) } returns events
        mockkObject(AppConfig)
    }

    @After fun tearDown() {
        ReadBook.chapterLayout = original
        ReadBook.prevTextChapter = null
        ReadBook.curTextChapter = null
        ReadBook.nextTextChapter = null
        ReadBook.book = null
        unmockkStatic(LiveEventBus::class)
        unmockkObject(AppConfig)
        unmockkStatic(PreferenceManager::class)
        unmockkStatic("splitties.init.AppCtxKt")
    }

    @Test fun defaultLayoutIsAvailableWithoutAppStartupAndDoesNotReplaceOverride() {
        assertSame(DefaultReadingLayoutPort, original)
        assertSame(original, provideReadingLayout())
        assertSame(port, ReadBook.chapterLayout)
    }

    @Test fun themeChangeStillCancelsCurrentAndAdjacentLayouts() {
        every { AppConfig.isNightTheme } returnsMany listOf(false, true, true)
        assertFalse(ReadBook.clearTextChapterIfThemeChanged())
        ReadBook.prevTextChapter = previous
        ReadBook.curTextChapter = current
        ReadBook.nextTextChapter = next
        clearMocks(previous, current, next, answers = false)
        assertTrue(ReadBook.clearTextChapterIfThemeChanged())
        assertFalse(ReadBook.clearTextChapterIfThemeChanged())
        verify(exactly = 1) { previous.cancelLayout(); current.cancelLayout(); next.cancelLayout() }
        assertNull(ReadBook.prevTextChapter)
        assertNull(ReadBook.curTextChapter)
        assertNull(ReadBook.nextTextChapter)
    }

    @Test fun unchangedSizeRetainsAllChaptersWithoutNotification() {
        every { port.upViewSize(600, 800, any()) } returns false
        ReadBook.upViewSize(600, 800)
        assertSame(previous, ReadBook.prevTextChapter)
        assertSame(current, ReadBook.curTextChapter)
        assertSame(next, ReadBook.nextTextChapter)
        verify(exactly = 0) { previous.cancelLayout(); current.cancelLayout(); next.cancelLayout(); events.post(any()) }
    }

    @Test fun changedSizeCancelsNeighborsBeforeNotifyingAndRetainsCurrent() {
        every { port.upViewSize(800, 600, any()) } returns true
        every { events.post(any()) } answers {
            assertNull(ReadBook.prevTextChapter)
            assertNull(ReadBook.nextTextChapter)
            assertEquals(arrayListOf(5), firstArg<ArrayList<Int>>())
        }
        ReadBook.upViewSize(800, 600)
        verifyOrder {
            port.upViewSize(800, 600, any())
            previous.cancelLayout()
            next.cancelLayout()
            events.post(arrayListOf(5))
        }
        assertSame(current, ReadBook.curTextChapter)
        verify(exactly = 0) { current.cancelLayout() }
    }
}
