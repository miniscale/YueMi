package io.legado.app.data.repository

import io.legado.app.domain.model.ReviewCardResponse
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class ReviewCardResponseCacheTest {
    private fun cache(now: () -> Long = { 1000L }, max: Int = 64, entries: Int = 16, total: Long = 4096) =
        ReviewCardResponseCache(Files.createTempDirectory("card-response").toFile(), max, total, entries, 100L, now)

    @Test fun rawResponseSurvivesExtractedContentAndCacheReopen() {
        val dir = Files.createTempDirectory("card-response").toFile()
        val first = ReviewCardResponseCache(dir)
        val response = ReviewCardResponse("<article>body</article><script>review</script>", "https://redirect/chapter")
        assertTrue(first.put("source/book/chapter/rules/account", "body", response))
        assertEquals(response, ReviewCardResponseCache(dir).get("source/book/chapter/rules/account", "body"))
        assertNull(first.get("source/book/chapter/rules/account", "edited body"))
    }
    @Test fun missingNeverSynthesizesBodyOrRequestsNetwork() {
        assertNull(cache().get("old chapter without raw response", "body"))
    }
    @Test fun identitiesCannotLeakAcrossSourceChapterRuleOrAccount() {
        val cache = cache()
        val original = listOf("source", "book", "chapter", "index", "rule", "account")
        cache.put(original.toString(), "body", ReviewCardResponse("RAW", "base"))
        original.indices.forEach { i ->
            val changed = original.toMutableList().also { it[i] = "other" }
            assertNull(cache.get(changed.toString(), "body"))
        }
    }
    @Test fun expirationAndClockRollbackAreMisses() {
        var now = 1000L
        val cache = cache({ now })
        cache.put("id", "body", ReviewCardResponse("RAW", "base"))
        now = 1101L
        assertNull(cache.get("id", "body"))
        now = 1000L
        cache.put("id", "body", ReviewCardResponse("RAW", "base"))
        now = 999L
        assertNull(cache.get("id", "body"))
    }
    @Test fun multibyteLimitIsCheckedAndNoPartialResponseStored() {
        val cache = cache(max = 5)
        assertFalse(cache.put("id", "body", ReviewCardResponse("汉汉", "base")))
        assertNull(cache.get("id", "body"))
        assertTrue(cache.put("id", "body", ReviewCardResponse("汉a", "base")))
        assertEquals("汉a", cache.get("id", "body")?.body)
        assertFalse(cache.put("id", "body", ReviewCardResponse("😀😀", "base")))
        assertNull(cache.get("id", "body"))
    }
    @Test fun globalCountAndBytesAreBounded() {
        val dir = Files.createTempDirectory("card-response").toFile()
        val cache = ReviewCardResponseCache(dir, 64, 128L, 2)
        repeat(5) { cache.put("id$it", "body", ReviewCardResponse("1234567890", "base")) }
        assertTrue(dir.listFiles()!!.size <= 2)
        assertTrue(dir.listFiles()!!.sumOf { it.length() } <= 128L)
    }
    @Test fun corruptOrOversizedFilesAreMisses() {
        val dir = Files.createTempDirectory("card-response").toFile()
        val cache = ReviewCardResponseCache(dir)
        cache.put("id", "body", ReviewCardResponse("RAW", "base"))
        dir.listFiles()!!.single().writeText("broken")
        assertNull(cache.get("id", "body"))
    }
    @Test fun cacheFailureDoesNotBreakChapterAndNoCredentialsInNames() {
        val dir = Files.createTempDirectory("card-response").toFile()
        val cache = ReviewCardResponseCache(dir)
        assertTrue(cache.put("secret token", "body", ReviewCardResponse("raw", "base")))
        assertTrue(dir.listFiles()!!.single().name.matches(Regex("[0-9a-f]{64}\\.rc")))
        val blocker = Files.createTempFile("card-file", ".tmp").toFile()
        assertFalse(ReviewCardResponseCache(blocker).put("id", "body", ReviewCardResponse("raw", "base")))
    }
}
