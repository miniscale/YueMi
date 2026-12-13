package io.legado.app.help.book

import io.legado.app.data.dao.ShelfKey
import io.legado.app.domain.model.BookShelfState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

/** 测试生产代码中的收集器，包括两个通知通道和查询索引。 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookshelfMatcherTest {
    private val a = ShelfKey("Book A", "Author A", "book-a")
    private val b = ShelfKey("Book B", "Author B", "book-b")

    @After
    fun clearSingletonKeys() = runTest {
        // 各用例的 runTest 会在清理开始前取消后台收集器。
        BookshelfMatcher.collectShelfKeys(flowOf(emptyList()))
    }

    private class Fixture(private val scope: TestScope) {
        private val keys = MutableSharedFlow<List<ShelfKey>>()
        private val initialVersion = BookshelfMatcher.version.value
        private var signals = 0

        init {
            // 在首次更新前注册；此处 SharedFlow 特意不重放。
            scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                BookshelfMatcher.refreshSignal.collect { signals++ }
            }
            scope.backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                BookshelfMatcher.collectShelfKeys(keys)
            }
        }

        suspend fun emit(value: List<ShelfKey>, expectedPublications: Int) {
            keys.emit(value)
            scope.runCurrent()
            assertEquals("version increments", initialVersion + expectedPublications, BookshelfMatcher.version.value)
            assertEquals("refresh signals", expectedPublications, signals)
        }
    }

    @Test
    fun `progress-only emissions and reading-order changes do not republish membership`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(listOf(a, b), 1)
        // flowShelfKeys 仅投影身份字段，因此进度写入产生相同或仅顺序不同的键。
        fixture.emit(listOf(a.copy(), b.copy()), 1)
        fixture.emit(listOf(b, a), 1)
        fixture.emit(listOf(a, b), 1)
        assertEquals(BookShelfState.IN_SHELF, BookshelfMatcher.getState("unused", "unused", a.bookUrl))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(a.name, a.author, null))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(a.name, "", null))
    }

    @Test
    fun `added and removed identities publish and update indexes`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(listOf(a), 1)
        fixture.emit(listOf(a, b), 2)
        assertEquals(BookShelfState.IN_SHELF, BookshelfMatcher.getState("unused", "unused", b.bookUrl))
        fixture.emit(listOf(b), 3)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, a.author, a.bookUrl))
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, "", null))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(b.name, b.author, null))
        fixture.emit(listOf(b.copy()), 3)
    }

    @Test
    fun `name author and url edits are each membership changes`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(listOf(a), 1)
        val renamed = a.copy(name = "Renamed A")
        fixture.emit(listOf(renamed), 2)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, a.author, null))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(renamed.name, renamed.author, null))
        val differentAuthor = renamed.copy(author = "Different author")
        fixture.emit(listOf(differentAuthor), 3)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(renamed.name, renamed.author, null))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(differentAuthor.name, differentAuthor.author, null))
        val differentUrl = differentAuthor.copy(bookUrl = "new-url")
        fixture.emit(listOf(differentUrl), 4)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState("unused", "unused", a.bookUrl))
        assertEquals(BookShelfState.IN_SHELF, BookshelfMatcher.getState("unused", "unused", differentUrl.bookUrl))
        fixture.emit(listOf(differentUrl.copy()), 4)
    }

    @Test
    fun `same-name identities retain different authors and urls`() = runTest {
        val fixture = Fixture(this)
        val sameName = a.copy(author = "Another author", bookUrl = "another-url")
        val sameNameAuthor = a.copy(bookUrl = "third-url")
        fixture.emit(listOf(a), 1)
        fixture.emit(listOf(a, sameName), 2)
        fixture.emit(listOf(a, sameName, sameNameAuthor), 3)
        fixture.emit(listOf(sameNameAuthor, sameName), 4)
        assertEquals(BookShelfState.IN_SHELF, BookshelfMatcher.getState("unused", "unused", sameNameAuthor.bookUrl))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(a.name, a.author, null))
        fixture.emit(listOf(sameName), 5)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, a.author, a.bookUrl))
        assertEquals(BookShelfState.SAME_NAME_AUTHOR, BookshelfMatcher.getState(a.name, sameName.author, null))
    }

    @Test
    fun `identity triples are compared rather than independent name author and url sets`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(listOf(a, b), 1)
        // 仅看三个查询索引，这次 URL 交换不会使其中任何一个发生变化。
        val swapped = listOf(a.copy(bookUrl = b.bookUrl), b.copy(bookUrl = a.bookUrl))
        fixture.emit(swapped, 2)
        fixture.emit(swapped.reversed(), 2)
    }

    @Test
    fun `initial empty is published and later empty transitions are not lost`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(emptyList(), 1)
        fixture.emit(emptyList(), 1)
        fixture.emit(listOf(a), 2)
        fixture.emit(emptyList(), 3)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, a.author, a.bookUrl))
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, "", null))
        fixture.emit(emptyList(), 3)
        fixture.emit(listOf(a), 4)
    }

    @Test
    fun `duplicate rows do not change unordered identity membership`() = runTest {
        val fixture = Fixture(this)
        fixture.emit(listOf(a, a, b), 1)
        fixture.emit(listOf(b, a), 1)
        fixture.emit(listOf(a, b, b), 1)
    }

    @Test
    fun `comparison keeps a snapshot when the upstream list is reused`() = runTest {
        val fixture = Fixture(this)
        val mutable = mutableListOf(a, b)
        fixture.emit(mutable, 1)
        mutable[0] = a.copy(name = "Changed name")
        fixture.emit(mutable, 2)
        assertEquals(BookShelfState.NOT_IN_SHELF, BookshelfMatcher.getState(a.name, a.author, null))
        fixture.emit(mutable.toList(), 2)
    }

    @Test
    fun `concurrent queries never lose an identity retained during rebuilds`() = runTest {
        val retained = ShelfKey("Retained", "Author", "retained-url")
        BookshelfMatcher.collectShelfKeys(flowOf(listOf(retained)))
        val querying = AtomicBoolean(true)
        val readerStarted = CompletableDeferred<Unit>()
        val reader = backgroundScope.async(Dispatchers.Default) {
            var misses = 0
            readerStarted.complete(Unit)
            while (querying.get()) {
                if (!BookshelfMatcher.isInShelf(retained.bookUrl, retained.name, retained.author)) misses++
                if (BookshelfMatcher.getState(retained.name, retained.author, retained.bookUrl) != BookShelfState.IN_SHELF) misses++
            }
            misses
        }
        readerStarted.await()
        try {
            withContext(Dispatchers.Default) {
                BookshelfMatcher.collectShelfKeys(flow {
                    repeat(30) { generation ->
                        emit(List(2000) { ShelfKey("Book $it", "Author", "$generation-$it") } + retained)
                    }
                })
            }
        } finally {
            querying.set(false)
        }
        assertEquals("完整刷新前后都保留的书不能短暂消失", 0, reader.await())
    }
}
