package io.legado.app.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheBookDispatchPolicyTest {

    @Test
    fun `empty idle model may be emitted so existing downloader cleanup can run`() {
        assertTrue(
            CacheBookDispatchPolicy.canProcessDownload(
                isLoading = false,
                waitingCount = 0,
                inFlightCount = 0,
                retryingCount = 0
            )
        )
    }

    @Test
    fun `model with only in flight chapters is not emitted again`() {
        assertFalse(
            CacheBookDispatchPolicy.canProcessDownload(
                isLoading = false,
                waitingCount = 0,
                inFlightCount = 1,
                retryingCount = 0
            )
        )
    }

    @Test
    fun `waiting work remains dispatchable alongside in flight chapters`() {
        assertTrue(
            CacheBookDispatchPolicy.canProcessDownload(
                isLoading = false,
                waitingCount = 1,
                inFlightCount = 1,
                retryingCount = 0
            )
        )
    }

    @Test
    fun `loading model is not emitted even when empty`() {
        assertFalse(
            CacheBookDispatchPolicy.canProcessDownload(
                isLoading = true,
                waitingCount = 0,
                inFlightCount = 0,
                retryingCount = 0
            )
        )
    }

    @Test
    fun `model waiting to retry is retained during its delay`() {
        assertFalse(
            CacheBookDispatchPolicy.canProcessDownload(
                isLoading = false,
                waitingCount = 0,
                inFlightCount = 0,
                retryingCount = 1
            )
        )
    }
}
