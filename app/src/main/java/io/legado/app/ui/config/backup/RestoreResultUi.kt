package io.legado.app.ui.config.backup

import android.content.Context
import io.legado.app.R
import io.legado.app.help.storage.BackupInfoHelper
import io.legado.app.help.storage.RestoreItemStatus
import io.legado.app.help.storage.RestoreResult
import io.legado.app.help.storage.RestoreStatus

/** 选择器、直接恢复和主页云端恢复共用文案，保留每项失败或冲突的原因。 */
internal fun RestoreResult.titleResource(): Int = when (status) {
    RestoreStatus.Complete -> R.string.restore_result_complete
    RestoreStatus.Partial -> R.string.restore_result_partial
    RestoreStatus.Failed -> R.string.restore_result_failed
}

internal fun RestoreResult.summary(context: Context): String = buildString {
    append(context.getString(R.string.restore_result_counts,
        items.count { it.status == RestoreItemStatus.Success },
        items.count { it.status == RestoreItemStatus.Skipped }, retryKeys.size))
    items.filter { it.key in retryKeys }.forEach { item ->
        val name = when (item.key) {
            "cardSettings" -> context.getString(R.string.restore_result_card)
            "readingRecords" -> context.getString(R.string.restore_result_records)
            "bookCache" -> context.getString(R.string.restore_result_cache)
            else -> BackupInfoHelper.getDisplayName(item.key)
        }
        append("\n\n$name：${item.error?.localizedMessage ?: item.status.name}")
    }
    append("\n\n")
    append(context.getString(R.string.restore_result_boundaries))
}
