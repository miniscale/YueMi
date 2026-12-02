package com.script.rhino

import androidx.collection.LruCache
import com.script.ScriptException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Exercises the production cache without compiling large scripts just to measure retention. */
class RhinoSourceCacheTest {
    private val register = RhinoScriptEngine::class.java.getDeclaredMethod("registerSource", String::class.java)
        .apply { isAccessible = true }
    @Suppress("UNCHECKED_CAST")
    private val cache = RhinoScriptEngine::class.java.getDeclaredField("sourceCache")
        .apply { isAccessible = true }.get(RhinoScriptEngine) as LruCache<String, String>

    @Before
    @After
    fun clearCache() = cache.evictAll()

    private fun register(source: String): String = register.invoke(RhinoScriptEngine, source) as String

    @Suppress("UNCHECKED_CAST")
    private fun sourceNames(): Map<String, String> = synchronized(cache) {
        val index = RhinoScriptEngine::class.java.getDeclaredField("sourceNames")
            .apply { isAccessible = true }.get(RhinoScriptEngine) as Map<String, String>
        index.toMap()
    }

    private fun assertIndexMatchesCache() {
        val expected = cache.snapshot().entries.associate { (name, source) -> source to name }
        assertEquals(expected, sourceNames())
    }

    @Test
    fun equalLargeSourcesRetainOneEntryAndReuseName() {
        val source = "x".repeat(481688)
        val name = register(source)
        repeat(30) {
            assertEquals(name, register(String(source.toCharArray())))
        }
        assertEquals(1, cache.snapshot().size)
        assertEquals(source, cache[name])
    }

    @Test
    fun distinctLargeSourcesStayWithinTwoMiB() {
        repeat(30) { register("$it:" + "x".repeat(481688)) }
        val snapshot = cache.snapshot()
        val retainedBytes = snapshot.entries.sumOf { (key, source) -> 192L + 2L * (key.length + source.length) }
        assertTrue("retained UTF-16 estimate: $retainedBytes", retainedBytes <= 2 * 1024 * 1024)
        assertEquals(retainedBytes, cache.size().toLong())
        assertTrue(snapshot.isNotEmpty())
        assertIndexMatchesCache()
    }

    @Test
    fun tinySourcesStillHaveAnEntryLimitAndDuplicateHitsRefreshRecency() {
        val oldest = register("oldest")
        val hot = register("hot")
        repeat(254) { register("small-$it") }
        assertEquals(hot, register(String("hot".toCharArray())))
        register("newest")
        assertEquals(256, cache.snapshot().size)
        assertFalse(cache.snapshot().containsKey(oldest))
        assertEquals("hot", cache[hot])
    }

    @Test
    fun hashCollisionDoesNotAliasSourceNames() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val first = register("Aa")
        val second = register("BB")
        assertNotEquals(first, second)
        assertEquals("Aa", cache[first])
        assertEquals("BB", cache[second])
        cache.remove(first)
        assertEquals(second, register(String("BB".toCharArray())))
        assertNotEquals(first, register("Aa"))
        assertIndexMatchesCache()
    }

    @Test
    fun concurrentEqualRegistrationsUseOneName() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val names = pool.invokeAll(List(40) { Callable { register("same".repeat(1000)) } })
                .map { it.get() }.toSet()
            assertEquals(1, names.size)
            assertEquals(1, cache.snapshot().size)
            assertIndexMatchesCache()
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun contentIndexDropsByteEvictionsAndExplicitRemovals() {
        val source = "old:" + "x".repeat(481688)
        val oldName = register(source)
        repeat(3) { register("$it:" + "x".repeat(481688)) }
        assertFalse(cache.snapshot().containsKey(oldName))
        assertFalse(sourceNames().containsKey(source))
        assertIndexMatchesCache()

        val newName = register(String(source.toCharArray()))
        assertNotEquals(oldName, newName)
        cache.remove(newName)
        assertFalse(sourceNames().containsKey(source))
        assertIndexMatchesCache()
    }

    @Test
    fun contentIndexDropsEntryEvictionsAndClearDoesNotReuseStaleNames() {
        val source = "oldest-indexed"
        val oldName = register(source)
        repeat(256) { register("entry-$it") }
        assertFalse(sourceNames().containsKey(source))
        assertIndexMatchesCache()
        val recentName = register("recent-indexed")
        cache.evictAll()
        assertTrue(cache.snapshot().isEmpty())
        assertTrue(sourceNames().isEmpty())
        assertNotEquals(oldName, register(source))
        assertNotEquals(recentName, register("recent-indexed"))
        assertIndexMatchesCache()
    }

    @Test
    fun concurrentRegistrationRemovalAndClearLeaveNoStaleContentIndex() {
        val pool = Executors.newFixedThreadPool(8) { task ->
            Thread(task, "rhino-source-cache-test").apply { isDaemon = true }
        }
        try {
            val tasks = List(8) { worker -> Callable {
                repeat(300) { iteration ->
                    val name = register("worker-$worker-source-${iteration % 40}")
                    when {
                        iteration % 29 == 0 -> cache.evictAll()
                        iteration % 7 == 0 -> cache.remove(name)
                    }
                }
            } }
            pool.invokeAll(tasks, 10, TimeUnit.SECONDS).forEach {
                assertFalse("Cache operations must not deadlock", it.isCancelled)
                it.get()
            }
            assertIndexMatchesCache()
            assertTrue(sourceNames().size <= 256)
            cache.evictAll()
            assertTrue(sourceNames().isEmpty())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun oversizedSourceDoesNotDisplaceRecentSources() {
        val recent = register("recent")
        register("x".repeat(2 * 1024 * 1024))
        assertEquals(mapOf(recent to "recent"), cache.snapshot())
        assertIndexMatchesCache()
    }

    @Test
    fun compiledScriptKeepsErrorContextAfterCacheEviction() {
        val compiled = RhinoScriptEngine.compile("var before = 1;\nthrow new Error('compiled-marker');\nvar after = 2;")
        cache.evictAll()
        try {
            compiled.eval(RhinoScriptEngine.getRuntimeScope(com.script.ScriptBindings()))
            fail("Expected script failure")
        } catch (error: ScriptException) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("Source context:"))
            assertTrue(error.message.orEmpty().contains("> 2: throw new Error('compiled-marker');"))
        }
    }

    @Test
    fun exceptionFromPreviouslyRegisteredFunctionUsesItsOwnSourceContext() {
        val scope = RhinoScriptEngine.getRuntimeScope(com.script.ScriptBindings())
        RhinoScriptEngine.eval("function libraryFailure() {\nthrow new Error('library-marker');\n}", scope)
        try {
            RhinoScriptEngine.eval("libraryFailure();", scope)
            fail("Expected script failure")
        } catch (error: ScriptException) {
            assertTrue(error.message.orEmpty(), error.message.orEmpty().contains("> 2: throw new Error('library-marker');"))
        }
    }
}
