package io.legado.app.help.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SplitBackupFailureTest {
    @Test
    fun cloudPackageFailureAfterLocalSuccessIsReportedAsPartialSuccess() = runTest {
        var retryIncremented = false
        var outcome: String? = null
        runCloudBackupAfterLocalSuccess(
            cloudBackup = { throw IllegalStateException("zip failed") },
            onFailure = {
                retryIncremented = true
                outcome = "failed"
            }
        )
        assertTrue(retryIncremented)
        assertEquals("failed", outcome)
    }

    @Test
    fun cancellationIsNotConvertedToPartialFailure() = runTest {
        var failureReported = false
        try {
            runCloudBackupAfterLocalSuccess(
                cloudBackup = { throw CancellationException("cancelled") },
                onFailure = { failureReported = true }
            )
            fail("取消必须继续传播")
        } catch (expected: CancellationException) {
            assertEquals("cancelled", expected.message)
        }
        assertFalse(failureReported)
    }
}
