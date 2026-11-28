package io.legado.app.ui.book.read

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ReadBook
import io.legado.app.ui.config.bubble.BubbleManageActivity
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.ui.book.read.page.entities.TextLine
import io.legado.app.ui.book.read.page.entities.TextPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Runs the real chapter editor, including its text watcher and Android IME connection. */
@RunWith(AndroidJUnit4::class)
class ContentEditDialogAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test
    fun currentPageCursorAndViewportSurviveOpeningTheKeyboard() = withEditor { dialog, _, _ ->
        val editor = dialog.binding.contentView
        val expected = onMain { editor.text.toString().indexOf(PAGE_MARKER) }
        assertTrue(expected > 100_000)
        val before = onMain { "selection=${editor.selectionStart}, scroll=${editor.scrollY}" }
        fun imeState(stage: String): String =
            "ime stage=$stage uptime=${SystemClock.uptimeMillis()} " +
                "attached=${editor.isAttachedToWindow} shown=${editor.isShown} " +
                "editorFocus=${editor.isFocused} hasFocus=${editor.hasFocus()} " +
                "windowFocus=${editor.hasWindowFocus()} rootWindowFocus=${editor.rootView.hasWindowFocus()} " +
                "windowToken=${editor.windowToken != null} " +
                "imeVisible=${ViewCompat.getRootWindowInsets(editor)?.isVisible(WindowInsetsCompat.Type.ime())} " +
                "windowFlags=${dialog.dialog?.window?.attributes?.flags} " +
                "softInputMode=${dialog.dialog?.window?.attributes?.softInputMode} " +
                "windowEditorFocus=${dialog.dialog?.window?.currentFocus === editor} " +
                "selection=${editor.selectionStart} scroll=${editor.scrollY}"
        onMain {
            val focusAccepted = editor.requestFocus()
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            evidence(imeState("before-show") + " requestFocus=$focusAccepted")
            val showAccepted = imm.showSoftInput(editor, 0)
            evidence(imeState("after-show") + " showSoftInput=$showAccepted requestFlags=0")
        }
        try {
            await("The IME must actually be visible") {
                ViewCompat.getRootWindowInsets(editor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            }
        } finally {
            onMain { evidence(imeState("visibility-check-finished")) }
            screenshot("editor-current-page-keyboard")
        }
        onMain {
            val targetLine = editor.layout.getLineForOffset(expected)
            val firstLine = editor.layout.getLineForVertical(editor.scrollY)
            evidence("page expected=$expected before=[$before] selection=${editor.selectionStart} " +
                "firstLine=$firstLine targetLine=$targetLine scroll=${editor.scrollY}")
            assertEquals("The caret must stay at the current page when the IME opens", expected, editor.selectionStart)
            assertTrue("The current-page line must remain visible", firstLine <= targetLine && targetLine <=
                editor.layout.getLineForVertical(editor.scrollY + editor.height - editor.compoundPaddingBottom))
        }
    }

    @Test
    fun longVisibleChapterImeEditsPreserveImagesAndTheEditableInstance() = withEditor { dialog, image, _ ->
        val editor = dialog.binding.contentView
        val original = onMain { editor.text }
        val durations = ArrayList<Long>()
        val connection = onMain {
            editor.requestFocus()
            editor.setSelection(editor.text.toString().indexOf(PAGE_MARKER))
            editor.onCreateInputConnection(EditorInfo())!!
        }
        repeat(24) { index ->
            val started = SystemClock.elapsedRealtimeNanos()
            onMain {
                assertTrue(connection.setComposingText("输入$index", 1))
                assertTrue(connection.commitText("正文$index", 1))
                assertTrue(connection.finishComposingText())
                assertTrue(connection.deleteSurroundingText(1, 0))
            }
            instrumentation.waitForIdleSync()
            durations += (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000
        }
        onMain {
            assertSame("Normal IME edits must not replace the whole Editable", original, editor.text)
            assertTrue(editor.text.contains("正文"))
            val method = ContentEditDialog::class.java.getDeclaredMethod("getEditorContent")
            method.isAccessible = true
            val source = method.invoke(dialog) as String
            assertTrue("The full hidden SVG tag must survive edits", source.contains(image))
            assertEquals(1, Regex("<img\\b").findAll(source).count())
            assertTrue("The cursor must stay near the edited page", editor.selectionStart > 100_000)
        }
        val sorted = durations.sorted()
        val p95 = sorted[(sorted.size * .95).toInt().coerceAtMost(sorted.lastIndex)]
        evidence("ime visibleChars=${onMain { editor.length() }} actions=${durations.size} " +
            "medianMs=${sorted[sorted.size / 2]} p95Ms=$p95 maxMs=${sorted.last()}")
        assertTrue("IME updates must finish without a one-second stall: $durations", sorted.last() < 1_000)
        screenshot("editor-long-visible-ime")
    }

    private fun withEditor(test: (ContentEditDialog, String, String) -> Unit) {
        val id = UUID.randomUUID().toString()
        val book = Book(bookUrl = "https://editor-fixture.invalid/$id", origin = "editor-fixture-$id",
            name = "EditorFixture-$id", author = "Instrumentation").apply {
            setUseReplaceRule(false)
            setReSegment(false)
        }
        val chapter = BookChapter(url = "chapter-$id", bookUrl = book.bookUrl, title = "Editor fixture", index = 0)
        val image = "<img src=\"data:image/svg+xml;base64,${"A".repeat(131_072)}\"/>"
        val source = buildString {
            append(image).append('\n')
            repeat(6_000) { line ->
                if (line == 4_200) append(PAGE_MARKER).append('\n')
                append("段落").append(line).append("：这是一段用于真实编辑控件和输入法验证的可见正文，保留行号以区分重复段落。\n")
            }
        }
        val previousBook = ReadBook.book
        val previousSource = ReadBook.bookSource
        val previousChapter = ReadBook.curTextChapter
        val previousIndex = ReadBook.durChapterIndex
        val previousPosition = ReadBook.durChapterPos
        val previousHide = AppConfig.contentEditHideImages
        var activity: BubbleManageActivity? = null
        var dialog: ContentEditDialog? = null
        try {
            appDb.bookDao.insert(book)
            appDb.bookChapterDao.insert(chapter)
            BookHelp.saveText(book, chapter, source)
            val processed = ContentProcessor.get(book.name, book.origin)
                .getContent(book, chapter, source, includeTitle = false).toString()
            val target = processed.indexOf(PAGE_MARKER)
            assertTrue(target > 0)
            val textChapter = TextChapter(chapter, 0, chapter.title, 1, false, false, false, null)
            val page = TextPage(index = 0, text = processed.substring(target, target + PAGE_MARKER.length + 45))
            page.addLine(TextLine(text = PAGE_MARKER, chapterPosition = target))
            (textChapter.pages as MutableList<TextPage>).add(page)
            textChapter.isCompleted = true
            onMain {
                ReadBook.book = book
                ReadBook.bookSource = null
                ReadBook.curTextChapter = textChapter
                ReadBook.durChapterIndex = 0
                ReadBook.durChapterPos = target
                AppConfig.contentEditHideImages = true
            }
            activity = instrumentation.startActivitySync(Intent(context, BubbleManageActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as BubbleManageActivity
            val host = activity
            dialog = onMain { ContentEditDialog().also { it.showNow(host.supportFragmentManager, "editor-fixture") } }
            val editorDialog = dialog
            await("The real editor must load the long cached chapter", 15_000) {
                editorDialog.binding.contentView.text.contains(PAGE_MARKER)
            }
            instrumentation.waitForIdleSync()
            test(editorDialog, image, processed)
        } finally {
            onMain {
                dialog?.let {
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(it.binding.contentView.windowToken, 0)
                    it.dismissNow()
                }
                activity?.finish()
                ReadBook.book = previousBook
                ReadBook.bookSource = previousSource
                ReadBook.curTextChapter = previousChapter
                ReadBook.durChapterIndex = previousIndex
                ReadBook.durChapterPos = previousPosition
                AppConfig.contentEditHideImages = previousHide
            }
            appDb.bookDao.delete(book)
            // The UUID book owns this directory exclusively; never remove another book's cache.
            BookHelp.getCacheDir(book).deleteRecursively()
        }
    }

    private fun evidence(message: String) {
        val file = File(context.getExternalFilesDir("task4-evidence"), "editor-metrics.txt")
        file.appendText(message + "\\n")
        instrumentation.sendStatus(0, Bundle().apply { putString("task4Evidence", message) })
    }

    private fun screenshot(name: String) {
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val file = File(context.getExternalFilesDir("task4-evidence"), "$name.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        Log.i(TAG, "screenshot=${file.absolutePath}")
    }

    private fun await(message: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            if (onMain(condition)) return
            SystemClock.sleep(40)
        }
        assertTrue(message, onMain(condition))
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    companion object {
        private const val TAG = "AppTag.ContentEditDialogTest"
        private const val PAGE_MARKER = "当前页唯一定位标记四千二百段"
    }
}
