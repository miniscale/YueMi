package io.legado.app.ui.config.bubble.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import io.legado.app.R
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.ui.config.review.NativeReviewCardPreviewView
import io.legado.app.ui.config.review.typeLabel
import io.legado.app.utils.toastOnUi

/** 旧包只读兼容窗口：只消费传入快照，不加载或保存全局设置，也不改写气泡包。 */
internal fun showLegacyBubbleTemplateDialog(
    context: Context,
    packageName: String,
    raw: String,
    onImport: () -> Unit,
): AlertDialog {
    // parse(null/blank) 的“默认模板”语义不适用于旧字段缺失的兼容入口。
    require(raw.isNotBlank())
    val template = NativeReviewCardTemplate.parse(raw)
    val padding = context.resources.getDimensionPixelSize(R.dimen.activity_horizontal_margin)
    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(padding, 0, padding, padding)
    }
    fun text(value: String, selectable: Boolean = false) {
        content.addView(TextView(context).apply {
            this.text = value
            setTextIsSelectable(selectable)
        })
    }
    text(context.getString(R.string.bubble_legacy_card_owner, packageName))
    text(context.getString(R.string.bubble_legacy_card_scope))
    if (template != null) {
        text(context.getString(R.string.bubble_legacy_card_preview_hint))
        // 独立本地示例，不读取 current()/open()，避免查看旧包触发迁移或私有草稿写入。
        val sample = NativeReviewCardSettings.Snapshot(template = template)
        for (type in NativeReviewCardSettings.TYPES) {
            text(typeLabel(type))
            content.addView(NativeReviewCardPreviewView(context).apply {
                setDraft(NativeReviewCardDrafts.Draft(base = sample, selectedType = type))
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    } else {
        text(context.getString(R.string.bubble_legacy_card_invalid))
    }
    text(context.getString(R.string.bubble_legacy_card_json))
    text(raw, selectable = true)
    val scroll = ScrollView(context).apply { addView(content) }
    return AlertDialog.Builder(context)
        .setTitle(R.string.bubble_legacy_card_template)
        .setView(scroll)
        .setNegativeButton(R.string.close, null)
        .setNeutralButton(R.string.copy, null)
        .setPositiveButton(R.string.bubble_legacy_card_import) { _, _ -> onImport() }
        .create().apply {
            setOnShowListener {
                getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = template != null
                getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText(
                        context.getString(R.string.bubble_legacy_card_template), raw,
                    ))
                    context.toastOnUi(R.string.bubble_legacy_card_copied)
                }
            }
            show()
        }
}
