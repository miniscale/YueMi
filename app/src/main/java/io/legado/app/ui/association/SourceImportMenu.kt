package io.legado.app.ui.association

import android.content.res.Resources
import android.view.MenuItem
import io.legado.app.R
import io.legado.app.constant.PreferKey

/** 书源与 RSS 导入页共用的偏好菜单绑定和选择计数展示。 */
internal class SourceImportMenu(
    private val savePreference: (String, Boolean) -> Unit
) {
    var enableLocate = false
        private set

    fun bindPreferences(
        item: (Int) -> MenuItem?,
        keepName: Boolean,
        keepGroup: Boolean,
        keepEnable: Boolean,
        showComment: Boolean,
        canShowLocate: Boolean
    ) {
        item(R.id.menu_keep_original_name)?.isChecked = keepName
        item(R.id.menu_keep_group)?.isChecked = keepGroup
        item(R.id.menu_keep_enable)?.isChecked = keepEnable
        item(R.id.menu_show_comment)?.isChecked = showComment
        item(R.id.menu_enable_locate)?.apply {
            isVisible = canShowLocate
            isChecked = enableLocate
        }
    }

    fun toggle(item: MenuItem, refreshRows: () -> Unit) {
        when (item.itemId) {
            R.id.menu_keep_original_name -> {
                item.isChecked = !item.isChecked
                savePreference(PreferKey.importKeepName, item.isChecked)
            }
            R.id.menu_keep_group -> {
                item.isChecked = !item.isChecked
                savePreference(PreferKey.importKeepGroup, item.isChecked)
            }
            R.id.menu_keep_enable -> {
                item.isChecked = !item.isChecked
                savePreference(PreferKey.importKeepEnable, item.isChecked)
            }
            R.id.menu_show_comment -> {
                item.isChecked = !item.isChecked
                savePreference(PreferKey.importShowComment, item.isChecked)
                refreshRows()
            }
            R.id.menu_enable_locate -> {
                item.isChecked = !item.isChecked
                enableLocate = item.isChecked
                refreshRows()
            }
        }
    }
}

internal fun ImportCandidates<*, *>.selectionText(resources: Resources): String {
    val text = if (isSelectAll) R.string.select_cancel_count else R.string.select_all_count
    return resources.getString(text, selectCount, items.size)
}
