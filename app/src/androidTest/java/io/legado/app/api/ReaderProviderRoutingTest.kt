package io.legado.app.api

import android.content.ContentValues
import android.content.pm.PermissionInfo
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookSource
import io.legado.app.data.entities.RssSource
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises real provider routing with disposable sources, preserving existing device data. */
@RunWith(AndroidJUnit4::class)
class ReaderProviderRoutingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val url = "https://reader-provider-test.invalid/${UUID.randomUUID()}"
    private val bookName = "provider book sentinel"
    private val rssName = "provider RSS sentinel"
    private val updatedName = "provider updated source"

    @Before
    fun setUp() {
        // Roll back nested deletion/recycle-bin transactions too, including expiry cleanup.
        appDb.beginTransaction()
        appDb.bookSourceDao.insert(BookSource(bookSourceUrl = url, bookSourceName = bookName))
        appDb.rssSourceDao.insert(RssSource(sourceUrl = url, sourceName = rssName))
    }

    @After
    fun tearDown() {
        appDb.endTransaction()
    }

    @Test
    fun insertRssSourceDoesNotUpdateBookSource() = assertInsert("rssSource/insert", rss = true)

    @Test
    fun insertRssSourcesDoesNotUpdateBookSource() = assertInsert("rssSources/insert", rss = true, batch = true)

    @Test
    fun queryRssSourceReturnsRssData() {
        val data = query("rssSource/query").getJSONObject("data")
        assertEquals(url, data.getString("sourceUrl"))
        assertEquals(rssName, data.getString("sourceName"))
        assertFalse(data.has("bookSourceUrl"))
    }

    @Test
    fun queryRssSourcesReturnsRssData() = assertListQuery("rssSources/query", rss = true)

    @Test
    fun deleteRssSourcesPreservesBookSourceWithSameUrl() {
        assertEquals(0, resolver.delete(uri("rssSources/delete"), "[${payload()}]", null))
        assertNull(appDb.rssSourceDao.getByKey(url))
        assertEquals(bookName, appDb.bookSourceDao.getBookSource(url)?.bookSourceName)
    }

    @Test
    fun insertBookSourceDoesNotUpdateRssSource() = assertInsert("bookSource/insert", rss = false)

    @Test
    fun insertBookSourcesDoesNotUpdateRssSource() = assertInsert("bookSources/insert", rss = false, batch = true)

    @Test
    fun queryBookSourceReturnsBookData() {
        val data = query("bookSource/query").getJSONObject("data")
        assertEquals(url, data.getString("bookSourceUrl"))
        assertEquals(bookName, data.getString("bookSourceName"))
        assertFalse(data.has("sourceUrl"))
    }

    @Test
    fun queryBookSourcesReturnsBookData() = assertListQuery("bookSources/query", rss = false)

    @Test
    fun deleteBookSourcesPreservesRssSourceWithSameUrl() {
        assertEquals(0, resolver.delete(uri("bookSources/delete"), "[${payload()}]", null))
        assertNull(appDb.bookSourceDao.getBookSource(url))
        assertEquals(rssName, appDb.rssSourceDao.getByKey(url)?.sourceName)
    }

    @Test
    fun unknownRoutesDoNotMutateEitherSource() {
        val unknown = uri("unknown/insert")
        assertNull(resolver.insert(unknown, ContentValues().apply { put("json", payload().toString()) }))
        assertNull(resolver.query(unknown, null, null, null, null))
        assertEquals(-1, resolver.delete(unknown, "[${payload()}]", null))
        assertEquals(bookName, appDb.bookSourceDao.getBookSource(url)?.bookSourceName)
        assertEquals(rssName, appDb.rssSourceDao.getByKey(url)?.sourceName)
    }

    @Test
    fun providerRequiresApplicationScopedSignaturePermission() {
        val permission = "${context.packageName}.permission.READ_WRITE"
        val provider = context.packageManager.resolveContentProvider(
            "${context.packageName}.readerProvider", 0
        )
        assertNotNull(provider)
        assertTrue(provider!!.exported)
        assertEquals(permission, provider.readPermission)
        assertEquals(permission, provider.writePermission)
        assertFalse(provider.grantUriPermissions)
        val info = context.packageManager.getPermissionInfo(permission, 0)
        assertEquals(PermissionInfo.PROTECTION_SIGNATURE, info.protectionLevel)
    }

    @Test
    fun unprivilegedShellCannotReadOrWriteProvider() {
        // Unknown paths avoid touching real data even if authorization regresses.
        val target = "content://${context.packageName}.readerProvider/unknown"
        val commands = listOf(
            "content query --uri $target",
            "content insert --uri $target --bind json:s:{}",
            "content delete --uri $target"
        )
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        for (command in commands) {
            val output = android.os.ParcelFileDescriptor.AutoCloseInputStream(
                automation.executeShellCommand("$command 2>&1")
            ).bufferedReader().use { it.readText() }
            assertTrue(output, output.contains("SecurityException"))
            assertTrue(output, output.contains("${context.packageName}.permission.READ_WRITE"))
        }
        assertEquals(bookName, appDb.bookSourceDao.getBookSource(url)?.bookSourceName)
        assertEquals(rssName, appDb.rssSourceDao.getByKey(url)?.sourceName)
    }

    private fun assertInsert(path: String, rss: Boolean, batch: Boolean = false) {
        val json = payload().toString().let { if (batch) "[$it]" else it }
        resolver.insert(uri(path), ContentValues().apply { put("json", json) })
        assertEquals(if (rss) updatedName else rssName, appDb.rssSourceDao.getByKey(url)?.sourceName)
        assertEquals(if (rss) bookName else updatedName, appDb.bookSourceDao.getBookSource(url)?.bookSourceName)
    }

    private fun assertListQuery(path: String, rss: Boolean) {
        val data = query(path).getJSONArray("data")
        val urlKey = if (rss) "sourceUrl" else "bookSourceUrl"
        val nameKey = if (rss) "sourceName" else "bookSourceName"
        val entry = (0 until data.length()).map { data.getJSONObject(it) }
            .firstOrNull { it.optString(urlKey) == url }
        assertNotNull("Expected $urlKey in $path", entry)
        assertEquals(if (rss) rssName else bookName, entry!!.getString(nameKey))
        assertFalse(entry.has(if (rss) "bookSourceUrl" else "sourceUrl"))
    }

    private fun query(path: String): JSONObject {
        val cursor = resolver.query(uri(path), null, null, null, null)
        assertNotNull("Provider must recognize $path", cursor)
        return cursor!!.use {
            assertTrue(it.moveToFirst())
            val result = JSONObject(it.getString(it.getColumnIndexOrThrow("result")))
            assertTrue(result.toString(), result.getBoolean("isSuccess"))
            result
        }
    }

    private fun uri(path: String): Uri = Uri.parse(
        "content://${context.applicationInfo.packageName}.readerProvider/$path"
    ).buildUpon().appendQueryParameter("url", url).build()

    // Both schemas deliberately share a key: misrouting must visibly damage the opposite sentinel.
    private fun payload() = JSONObject().apply {
        put("sourceUrl", url)
        put("sourceName", updatedName)
        put("bookSourceUrl", url)
        put("bookSourceName", updatedName)
    }
}
