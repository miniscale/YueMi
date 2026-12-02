package io.legado.app.ui.book.read.nativeReview

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class NativeReviewViewModelTest {

    private val key = "native-review-page-test"
    private val source = "native://review,{\"nativeCard\":\"" +
        """{"v":1,"kind":"godReview","text":"review","paragraphId":"42"}"""
            .encodeUtf8().base64() + "\",\"padding\":\"${"x".repeat(32_000)}\"}"

    @Test
    fun `configuration recreation keeps the card and lease until final exit`() = runTest {
        val cache = SourceCache(source)
        val store = ViewModelStore()
        try {
            val first = viewModel(store, cache)
            assertNotNull(first.card)
            assertEquals(1, cache.references)

            // A configuration change reuses the store with a new provider, even if the LRU evicted the raw source.
            cache.source = null
            val recreated = viewModel(store, cache)
            assertSame(first, recreated)
            assertSame(first.card, recreated.card)
            assertEquals(1, cache.retains)
            assertEquals(0, cache.releases)
        } finally {
            store.clear()
        }
        assertEquals(1, cache.releases)
        assertEquals(0, cache.references)
    }

    @Test
    fun `normal exit releases the source and a fresh store cannot reopen it`() = runTest {
        val cache = SourceCache(source)
        val firstStore = ViewModelStore()
        try {
            assertNotNull(viewModel(firstStore, cache).card)
        } finally {
            firstStore.clear()
        }
        assertNull(cache.source)
        assertEquals(0, cache.references)

        val freshStore = ViewModelStore()
        try {
            assertNull(viewModel(freshStore, cache).card)
        } finally {
            freshStore.clear()
        }
        assertEquals(cache.retains, cache.releases)
    }

    @Test
    fun `independent screens share the source until the last screen exits`() = runTest {
        val cache = SourceCache(source)
        val firstStore = ViewModelStore()
        val secondStore = ViewModelStore()
        try {
            viewModel(firstStore, cache)
            viewModel(secondStore, cache)
            firstStore.clear()
            assertNotNull(cache.source)
            assertNotNull(viewModel(secondStore, cache).card)
            assertEquals(1, cache.references)
        } finally {
            firstStore.clear()
            secondStore.clear()
        }
        assertNull(cache.source)
        assertEquals(2, cache.retains)
        assertEquals(2, cache.releases)
    }

    @Test
    fun `inline source never acquires or releases an unrelated cache key`() = runTest {
        val cache = SourceCache(source)
        val store = ViewModelStore()
        try {
            assertNotNull(viewModel(store, cache, inlineSource = source).card)
        } finally {
            store.clear()
        }
        assertEquals(0, cache.retains)
        assertEquals(0, cache.releases)
        assertFalse(cache.source.isNullOrEmpty())
    }

    @Test
    fun `invalid cached card is rejected and its lease is released on exit`() = runTest {
        val cache = SourceCache("invalid")
        val store = ViewModelStore()
        try {
            assertNull(viewModel(store, cache).card)
        } finally {
            store.clear()
        }
        assertNull(cache.source)
        assertEquals(1, cache.releases)
        assertEquals(0, cache.references)
    }

    private fun viewModel(
        store: ViewModelStore,
        cache: SourceCache,
        inlineSource: String? = null,
    ): NativeReviewViewModel = ViewModelProvider(
        store,
        viewModelFactory {
            initializer {
                NativeReviewViewModel(inlineSource, key, cache::retain, cache::release)
            }
        },
    )[NativeReviewViewModel::class.java]

    // Mirrors NativeReviewPage's reference-counted retain/release contract; no Android cache runtime is needed.
    private class SourceCache(var source: String?) {
        var references = 0
        var retains = 0
        var releases = 0

        fun retain(key: String): String? {
            require(key == "native-review-page-test")
            retains++
            references++
            return source
        }

        fun release(key: String) {
            require(key == "native-review-page-test")
            releases++
            references--
            if (references == 0) source = null
        }
    }
}
