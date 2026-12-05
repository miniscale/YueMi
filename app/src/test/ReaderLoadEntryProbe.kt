// MNT-770E0 独立 JVM 夹具：由 reader_publication_probe.py 注入真实 ReadBook 入口和共用函数。
// 仅内容处理/界面协作者为替身；使用真实 Coroutine 包装、Job、Mutex、Channel。
import io.legado.app.help.coroutine.Coroutine
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

class Book(val name: String = "book", val origin: String = "local") {
    fun getUseReplaceRule() = true
    fun toReplaceBook() = this
    fun getPageAnim() = 0
    fun getBookSource() = Unit
}
class BookChapter(val index: Int) {
    fun getDisplayTitle(rules: Unit, use: Boolean, replaceBook: Book) = "title"
}
class LazyContentManager
class Page(val index: Int) { fun containPos(pos: Int) = index == pos }
class TextChapter(val owner: CoroutineScope) {
    val layoutChannel = Channel<Page>(Channel.UNLIMITED)
    var lazyContent: LazyContentManager? = null
    var useLazyLoading = false
    // 模拟 provider 在传入的 Scope 下启动排版：入口取消必须取消它。
    val layoutJob = owner.launch(start = CoroutineStart.UNDISPATCHED) { awaitCancellation() }
    fun cancelLayout() { layoutJob.cancel() }
}
object ContentProcessor {
    fun get(name: String, origin: String) = this
    fun getTitleReplaceRules() = Unit
    fun getContent(book: Book, chapter: BookChapter, content: String, includeTitle: Boolean) = content
}
object LayoutContext { fun capture(book: Book, source: Unit, anim: Int) = Unit }
object ChapterProvider {
    val created = Channel<TextChapter>(Channel.UNLIMITED)
    fun getTextChapterAsync(scope: CoroutineScope, book: Book, chapter: BookChapter,
        displayTitle: String, contents: String, chapterSize: Int, context: Unit): TextChapter {
        return TextChapter(scope).also { check(created.trySend(it).isSuccess) }
    }
}
object ReadConstants { const val SCROLL_PAGE_UPDATE_THRESHOLD = 3 }
object AppLog {
    fun put(message: String, error: Throwable) { throw AssertionError(message, error) }
    fun putReaderDebug(message: String) {}
}
object appCtx { fun toastOnUi(message: String) {} }
val Throwable.stackTraceStr get() = stackTraceToString()
interface Callback {
    fun upMenuView() {}
    fun upContent(offset: Int, reset: Boolean) {}
    fun onLayoutPageCompleted(index: Int, page: Page) {}
    fun contentLoadFinish() {}
}
object ReadBook : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Unconfined) {
    var book: Book? = null
    var durChapterIndex = 0
    var durChapterPos = 0
    var durPageIndex = 0
    var simulatedChapterSize = 0
    var isScroll = false
    var callBack: Callback? = null
    var curTextChapter: TextChapter? = null
    var prevTextChapter: TextChapter? = null
    var nextTextChapter: TextChapter? = null
    private val chapterLoadingJobs = ConcurrentHashMap<Int, Coroutine<*>>()
    private val reviewCardLayouts = ConcurrentHashMap<Int, Any>()
    private val curChapterLoadingLock = Mutex()
    private val prevChapterLoadingLock = Mutex()
    private val nextChapterLoadingLock = Mutex()
    fun removeLoading(index: Int) {}
    private fun beginReviewCardLayout(chapter: BookChapter) = Any().also {
        reviewCardLayouts[chapter.index] = it
    }
    private suspend fun checkReviewCardLayout(ticket: Any, targetBook: Book, chapter: BookChapter) {
        currentCoroutineContext().ensureActive()
        if (reviewCardLayouts[chapter.index] !== ticket || book !== targetBook ||
            chapter.index !in durChapterIndex - 1..durChapterIndex + 1) {
            throw CancellationException("review_card_layout_superseded")
        }
    }
    private suspend fun loadReviewCards(book: Book, chapter: BookChapter,
        content: String, contents: String, ticket: Any) = contents
    private fun curPageChanged() {}
    // READER_LOAD_IMPLEMENTATION
}

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderLoadEntryProbe {
    private val book = Book()
    @Before fun setup() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        ReadBook.book = book
        ReadBook.durChapterIndex = 0
        ReadBook.curTextChapter = null
        ReadBook.prevTextChapter = null
        ReadBook.nextTextChapter = null
        ReadBook.callBack = null
    }
    @After fun cleanup() {
        ReadBook.coroutineContext.cancelChildren()
        while (ChapterProvider.created.tryReceive().isSuccess) { /* 清空夹具结果 */ }
        Dispatchers.resetMain()
    }
    private suspend fun created() = withTimeout(5_000) { ChapterProvider.created.receive() }

    @Test fun `ordinary reload cancels its former layout child and registers success before start`() = runBlocking {
        val chapter = BookChapter(0)
        val finished = CompletableDeferred<Unit>()
        ReadBook.contentLoadFinish(book, chapter, "first", resetPageOffset = true)
        val first = created()
        assertNotSame(ReadBook, first.owner)
        ReadBook.contentLoadFinish(book, chapter, "second", resetPageOffset = true,
            success = { finished.complete(Unit) })
        val second = created()
        withTimeout(5_000) { first.layoutJob.join() }
        assertTrue(first.layoutJob.isCancelled)
        second.layoutChannel.close()
        second.layoutJob.cancel()
        withTimeout(5_000) { finished.await() }
    }

    @Test fun `await uses reader scope and caller cancellation leaves layout child owned by reader`() = runBlocking {
        val caller = launch { ReadBook.contentLoadFinishAwait(book, BookChapter(0), "body", resetPageOffset = true) }
        val chapter = created()
        assertSame(ReadBook, chapter.owner)
        caller.cancelAndJoin()
        assertTrue(chapter.layoutJob.isActive)
    }

    @Test fun `lazy binds manager before callbacks and uses reader scope`() = runBlocking {
        val manager = LazyContentManager()
        val published = CompletableDeferred<Unit>()
        ReadBook.callBack = object : Callback {
            override fun upMenuView() {
                assertSame(manager, ReadBook.curTextChapter!!.lazyContent)
                assertTrue(ReadBook.curTextChapter!!.useLazyLoading)
                published.complete(Unit)
            }
        }
        val caller = launch { ReadBook.contentLoadFinishLazy(book, BookChapter(0), "body", manager) }
        val chapter = created()
        assertSame(ReadBook, chapter.owner)
        withTimeout(5_000) { published.await() }
        caller.cancelAndJoin()
        assertTrue(chapter.layoutJob.isActive)
    }

    @Test fun `cancelled flag and chapters outside reading window never prepare a layout`() = runBlocking {
        ReadBook.contentLoadFinish(book, BookChapter(0), "body", resetPageOffset = true, canceled = true)
        ReadBook.contentLoadFinish(book, BookChapter(2), "body", resetPageOffset = true)
        ReadBook.contentLoadFinishAwait(book, BookChapter(2), "body", resetPageOffset = true)
        ReadBook.contentLoadFinishLazy(book, BookChapter(2), "body", null)
        assertTrue(ChapterProvider.created.tryReceive().isFailure)
    }
}
