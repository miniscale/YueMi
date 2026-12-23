package io.legado.app.help.storage

import java.util.concurrent.TimeUnit

/** 根据自动备份设置、成功时间和退避期选择本次执行的目标。 */
internal object BackupSchedule {
    private val day = TimeUnit.DAYS.toMillis(1)

    enum class Target { None, Local, Cloud, Both }

    fun target(
        enabled: Boolean,
        localEnabled: Boolean,
        cloudEnabled: Boolean,
        isLocalDue: () -> Boolean,
        isCloudDue: () -> Boolean
    ): Target {
        if (!enabled) return Target.None
        val local = localEnabled && isLocalDue()
        val cloud = cloudEnabled && isCloudDue()
        return when {
            local && cloud -> Target.Both
            local -> Target.Local
            cloud -> Target.Cloud
            else -> Target.None
        }
    }

    fun isLocalDue(lastSuccess: Long, now: Long): Boolean = lastSuccess + day < now

    fun isCloudDue(lastSuccess: Long, lastAttempt: Long, retryCount: Int, now: Long): Boolean {
        if (lastSuccess + day >= now) return false
        val wait = when (retryCount) {
            0 -> 0L
            1 -> TimeUnit.HOURS.toMillis(1)
            2 -> TimeUnit.HOURS.toMillis(6)
            else -> day
        }
        return lastAttempt + wait < now
    }

    /** 仅当本次确实开始了云端备份、且尚未被上传阶段计数时记录打包失败。 */
    internal fun shouldRecordCloudPackagingFailure(
        attemptBefore: Long,
        attemptAfter: Long,
        successBefore: Long,
        successAfter: Long,
        cloudOutcomeRecorded: Boolean,
    ): Boolean = !cloudOutcomeRecorded && attemptAfter > attemptBefore && successAfter <= successBefore
}
