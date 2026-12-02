package io.legado.app.help.http

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import io.legado.app.data.AppDatabase
import io.legado.app.data.appDb
import io.legado.app.data.dao.UrlRecordDao
import io.legado.app.data.entities.UrlRecord
import io.legado.app.data.repository.debug.DebugEventCenter
import io.legado.app.help.config.AppConfig
import io.legado.app.model.debug.DebugLevel
import io.mockk.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import splitties.init.appCtx
import java.io.IOException

class UrlRecordInterceptorTest {
    private val dao = mockk<UrlRecordDao>(relaxed = true)
    private val records = mutableListOf<UrlRecord>()
    private val request = Request.Builder().url("https://example.org/path").build()

    @Before
    fun setUp() {
        val context = mockk<Context>(relaxed = true)
        val preferences = mockk<SharedPreferences>(relaxed = true)
        mockkStatic("splitties.init.AppCtxKt")
        every { appCtx } returns context
        mockkStatic(PreferenceManager::class)
        every { PreferenceManager.getDefaultSharedPreferences(context) } returns preferences
        every { preferences.getBoolean(any(), any()) } answers { secondArg() }
        every { preferences.getString(any(), any()) } answers { secondArg() }
        every { preferences.getInt(any(), any()) } answers { secondArg() }
        mockkObject(AppConfig)
        every { AppConfig.recordUrl } returns false
        every { AppConfig.debugLogFloatingBall } returns true
        val database = mockk<AppDatabase>()
        every { database.urlRecordDao } returns dao
        mockkStatic("io.legado.app.data.AppDatabaseKt")
        every { appDb } returns database
        every { dao.insert(*anyVararg()) } answers {
            records.addAll(firstArg<Array<UrlRecord>>().toList())
        }
        DebugEventCenter.clearSync()
    }

    @After
    fun tearDown() {
        awaitLogging()
        DebugEventCenter.clearSync()
        unmockkAll()
    }

    @Test
    fun debugCollectionDoesNotRequireDatabaseRecording() {
        val response = intercept(request)
        awaitLogging()
        assertEquals(200, response.code)
        assertEquals(1, DebugEventCenter.eventCount)
        verify(exactly = 0) { dao.insert(*anyVararg()) }
    }

    @Test
    fun debugCollectionRunsWhenDownstreamShortCircuits() {
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        // A Cronet-like downstream interceptor returns directly without another proceed call.
        every { chain.proceed(request) } returns Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(204)
            .message("No Content")
            .build()

        val response = UrlRecordInterceptor.intercept(chain)
        awaitLogging()

        assertEquals(204, response.code)
        assertEquals(1, DebugEventCenter.eventCount)
        verify(exactly = 1) { chain.proceed(request) }
        verify(exactly = 0) { dao.insert(*anyVararg()) }
    }

    @Test
    fun databaseRecordingDoesNotEnableDebugCollection() {
        every { AppConfig.recordUrl } returns true
        every { AppConfig.debugLogFloatingBall } returns false
        intercept(request)
        awaitLogging()
        assertEquals(1, records.size)
        assertEquals(0, DebugEventCenter.eventCount)
    }

    @Test
    fun disabledLoggingDoesNotInspectBody() {
        every { AppConfig.debugLogFloatingBall } returns false
        val body = mockk<RequestBody>()
        intercept(request.newBuilder().post(body).build())
        awaitLogging()
        verify { body wasNot Called }
        assertEquals(0, DebugEventCenter.eventCount)
        assertTrue(records.isEmpty())
    }

    @Test
    fun unsafeBodiesAreNeverReplayed() {
        for (body in listOf(CountingBody(-1), CountingBody(1001),
            CountingBody(1, oneShot = true), CountingBody(1, duplex = true))) {
            intercept(request.newBuilder().post(body).build())
            awaitLogging()
            assertEquals(0, body.writes)
        }
    }

    @Test
    fun smallRepeatableBodyIsCapturedWithinByteLimit() {
        every { AppConfig.recordUrl } returns true
        val body = CountingBody(1000)
        intercept(request.newBuilder().post(body).build())
        awaitLogging()
        assertEquals(1, body.writes)
        assertEquals(1000, records.single().requestBody!!.toByteArray().size)
    }

    @Test
    fun nullMessageFailureIsErrorAndOriginalExceptionIsRethrown() {
        val failure = IOException()
        assertSame(failure, assertThrows(IOException::class.java) { intercept(request, failure) })
        awaitLogging()
        val event = DebugEventCenter.getRecentLogs().single()
        assertEquals(DebugLevel.ERROR, event.level)
        assertSame(failure, event.throwable)
        assertTrue(event.detail!!.contains("IOException"))
        assertTrue(event.duration!! >= 0)
    }

    @Test
    fun debugUrlRedactsUserInfoAndSensitiveQueryParameters() {
        for (query in listOf("", "?token=secret&keep=value")) {
            DebugEventCenter.clearSync()
            val credentialed = Request.Builder()
                .url("https://user:password@example.org/path$query")
                .build()

            intercept(credentialed)
            awaitLogging()

            val eventUrl = DebugEventCenter.getRecentLogs().first().url!!
            assertFalse(eventUrl.contains("user"))
            assertFalse(eventUrl.contains("password"))
            assertFalse(eventUrl.contains("secret"))
            if (query.isNotEmpty()) assertTrue(eventUrl.contains("keep=value"))
        }
    }

    @Test
    fun debugUrlSanitizationPreservesEncodingAndOnlyRedactsSensitiveParameterValues() {
        val original = Request.Builder()
            .url("https://user:password@example.org/a%2Fb?keep=a%26b%3Dc&ToKeN=first&token=second&%74oken=third&tokenized=keep&x%3Dtoken=visible#part%26value")
            .build()
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns original
        every { chain.proceed(original) } returns Response.Builder()
            .request(original).protocol(Protocol.HTTP_1_1).code(200).message("OK").build()

        val response = UrlRecordInterceptor.intercept(chain)
        awaitLogging()

        assertEquals(200, response.code)
        verify(exactly = 1) { chain.proceed(original) }
        val eventUrl = DebugEventCenter.getRecentLogs().single().url!!
        assertEquals(
            "https://example.org/a%2Fb?keep=a%26b%3Dc&ToKeN=***&token=***&%74oken=***&tokenized=keep&x%3Dtoken=visible#part%26value",
            eventUrl
        )
        assertEquals(
            "https://user:password@example.org/a%2Fb?keep=a%26b%3Dc&ToKeN=first&token=second&%74oken=third&tokenized=keep&x%3Dtoken=visible#part%26value",
            original.url.toString()
        )
    }

    @Test
    fun bodyInspectionFailureDoesNotReplaceResponseOrNetworkFailure() {
        val body = object : RequestBody() {
            override fun contentType(): MediaType? = null
            override fun contentLength(): Long = throw IllegalStateException("inspection")
            override fun writeTo(sink: BufferedSink) = error("must not write")
        }
        val post = request.newBuilder().post(body).build()
        assertEquals(200, intercept(post).code)
        val failure = IOException("network")
        assertSame(failure, assertThrows(IOException::class.java) { intercept(post, failure) })
        awaitLogging()
        assertEquals(2, DebugEventCenter.eventCount)
    }

    @Test
    fun databaseFailureDoesNotPreventDebugEvent() {
        every { AppConfig.recordUrl } returns true
        every { dao.insert(*anyVararg()) } throws IllegalStateException("database")
        assertEquals(200, intercept(request).code)
        awaitLogging()
        assertEquals(1, DebugEventCenter.eventCount)
    }

    @Test
    fun cancelAllAllowsLaterRequestsToBeLogged() {
        UrlRecordInterceptor.cancelAll()
        intercept(request)
        awaitLogging()
        assertEquals(1, DebugEventCenter.eventCount)
    }

    @Test
    fun responseIsAssociatedWithItsDebugEventAndOnlyCapturedWhenEnabled() {
        val body = "response".toResponseBody("application/json".toMediaType())
        val response = interceptResponse(body)
        awaitLogging()
        val event = DebugEventCenter.getRecentLogs().single()
        assertEquals("", DebugResponseStore.snapshot(event.id)!!.text)
        assertEquals("response", response.body!!.string())
        assertEquals("response", DebugResponseStore.snapshot(event.id)!!.text)

        every { AppConfig.debugLogFloatingBall } returns false
        every { AppConfig.recordUrl } returns true
        val urlOnly = "url only".toResponseBody("text/plain".toMediaType())
        assertSame(urlOnly, interceptResponse(urlOnly).body)
        every { AppConfig.recordUrl } returns false
        val disabled = "disabled".toResponseBody("text/plain".toMediaType())
        assertSame(disabled, interceptResponse(disabled).body)
    }

    @Test
    fun clearingEventsInvalidatesInFlightResponseTokens() {
        for (suspendClear in listOf(false, true)) {
            val response = interceptResponse("body".toResponseBody("text/plain".toMediaType()))
            awaitLogging()
            val event = DebugEventCenter.getRecentLogs().single()
            assertNotNull(DebugResponseStore.snapshot(event.id))
            if (suspendClear) runBlocking { DebugEventCenter.clear() } else DebugEventCenter.clearSync()
            assertEquals("body", response.body!!.string())
            assertNull(DebugResponseStore.snapshot(event.id))
        }
    }

    @Test
    fun responseReturningAfterClearOrDisableDoesNotReviveOldDebugData() {
        for (disable in listOf(false, true)) {
            DebugEventCenter.clearSync()
            every { AppConfig.debugLogFloatingBall } returns true
            val body = "old".toResponseBody("text/plain".toMediaType())
            val chain = mockk<Interceptor.Chain>()
            every { chain.request() } returns request
            every { chain.proceed(request) } answers {
                if (disable) every { AppConfig.debugLogFloatingBall } returns false
                DebugEventCenter.clearSync()
                // Re-enable before this old request returns: the generation must still reject it.
                every { AppConfig.debugLogFloatingBall } returns true
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(body).build()
            }
            val response = UrlRecordInterceptor.intercept(chain)
            awaitLogging()
            assertSame(body, response.body)
            assertEquals("old", response.body!!.string())
            assertEquals(0, DebugEventCenter.eventCount)
            val fresh = interceptResponse("new".toResponseBody("text/plain".toMediaType()))
            awaitLogging()
            val event = DebugEventCenter.getRecentLogs().single()
            assertEquals("new", fresh.body!!.string())
            assertEquals("new", DebugResponseStore.snapshot(event.id)!!.text)
        }
    }

    private fun interceptResponse(body: ResponseBody): Response {
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        every { chain.proceed(request) } returns Response.Builder()
            .request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body).build()
        return UrlRecordInterceptor.intercept(chain)
    }

    private fun intercept(request: Request, failure: IOException? = null): Response {
        val chain = mockk<Interceptor.Chain>()
        every { chain.request() } returns request
        every { chain.proceed(request) } answers {
            if (failure != null) throw failure
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").build()
        }
        return UrlRecordInterceptor.intercept(chain)
    }

    private fun awaitLogging() = runBlocking {
        val field = UrlRecordInterceptor::class.java.getDeclaredField("scope")
        field.isAccessible = true
        val scope = field.get(UrlRecordInterceptor) as CoroutineScope
        scope.coroutineContext[Job]!!.children.toList().joinAll()
    }

    private class CountingBody(
        private val length: Long,
        private val oneShot: Boolean = false,
        private val duplex: Boolean = false
    ) : RequestBody() {
        var writes = 0
        override fun contentType(): MediaType? = null
        override fun contentLength() = length
        override fun isOneShot() = oneShot
        override fun isDuplex() = duplex
        override fun writeTo(sink: BufferedSink) {
            writes++
            sink.writeUtf8("x".repeat(length.coerceAtLeast(1).toInt()))
        }
    }
}
