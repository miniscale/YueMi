package io.legado.app.help.book

import io.legado.app.data.dao.ShelfKey
import io.legado.app.domain.model.BookShelfState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Test

/** Exercises the production collector, including both notification channels and lookup indexes. */
@OptIn(ExperimentalCoroutinesApi::class)
class BookshelfMatcherTest {
    private val a = ShelfKey("Book A", "Author A", "book-a")
    private val b = ShelfKey("Book B", "Author B", "book-b")

    @After
    fun clearSingletonKeys() = runTest {
        // Background collectors are cancelled by runTest before cleanup starts.
        BookshelfMatcher.collectShelfKeys(flowOf(emptyList()))
    }

    private class Fixture(private val scope: TestScope) {
        private val keys = MutableSharedFlow<List<ShelfKey>>()
        private val initialVersion = BookshelfMatcher.version.value
        private var signals = 0

        init {
            // Register before the first update; SharedFlow deliberately has no replay.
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
        // flowShelfKeys projects only identity, so progress writes yield identical/reordered keys.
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
        // The three lookup indexes alone would all be unchanged by this URL swap.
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
}
