package io.legado.app.help.storage

import io.legado.app.help.storage.BackupSchedule.Target
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupScheduleTest {
    private val day = TimeUnit.DAYS.toMillis(1)
    private val now = 10 * day

    @Test
    fun masterSwitchOffSkipsEvenIfBothTargetsAreEnabled() {
        assertEquals(
            Target.None,
            BackupSchedule.target(false, true, true, { error("本地不应检查") }, { error("云端不应检查") })
        )
    }

    @Test
    fun enabledTargetsAreSelectedIndependently() {
        assertEquals(Target.None, target(localEnabled = false, cloudEnabled = false))
        assertEquals(Target.Local, target(cloudEnabled = false))
        assertEquals(Target.Cloud, target(localEnabled = false))
        assertEquals(Target.Both, target())
    }

    @Test
    fun onlyDueTargetsAreSelected() {
        assertEquals(Target.None, target(localDue = false, cloudDue = false))
        assertEquals(Target.Local, target(cloudDue = false))
        assertEquals(Target.Cloud, target(localDue = false))
    }

    @Test
    fun localBackupIsDueOnlyAfterTwentyFourHours() {
        assertFalse(BackupSchedule.isLocalDue(now - day, now))
        assertTrue(BackupSchedule.isLocalDue(now - day - 1, now))
    }

    @Test
    fun cloudBackupAlsoRequiresAnExpiredSuccessWindow() {
        assertFalse(BackupSchedule.isCloudDue(now - day, 0, 0, now))
        assertTrue(BackupSchedule.isCloudDue(now - day - 1, 0, 0, now))
    }

    @Test
    fun cloudRetryUsesExistingZeroOneSixAndTwentyFourHourBoundaries() {
        val waits = listOf(0L, 1L, 6L, 24L, 24L)
        waits.forEachIndexed { failures, hours ->
            val lastAttempt = now - TimeUnit.HOURS.toMillis(hours)
            assertFalse(BackupSchedule.isCloudDue(0, lastAttempt, failures, now))
            assertTrue(BackupSchedule.isCloudDue(0, lastAttempt - 1, failures, now))
        }
    }

    @Test
    fun cloudPackagingFailureCountsOnlyWhenThisRunStartedCloudBackup() {
        assertTrue(BackupSchedule.shouldRecordCloudPackagingFailure(10, 11, 20, 20, false))
        assertFalse(BackupSchedule.shouldRecordCloudPackagingFailure(10, 10, 20, 20, false))
    }

    @Test
    fun cloudSuccessOrPreviouslyCountedUploadDoesNotCountPackagingFailureAgain() {
        assertFalse(BackupSchedule.shouldRecordCloudPackagingFailure(10, 11, 20, 21, false))
        assertFalse(BackupSchedule.shouldRecordCloudPackagingFailure(10, 11, 20, 20, true))
    }

    private fun target(
        localEnabled: Boolean = true,
        cloudEnabled: Boolean = true,
        localDue: Boolean = true,
        cloudDue: Boolean = true
    ): Target = BackupSchedule.target(true, localEnabled, cloudEnabled, { localDue }, { cloudDue })
}
