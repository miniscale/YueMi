package io.legado.app.ui.config.review

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.text.InputFilter
import android.text.InputType
import androidx.preference.PreferenceScreen
import androidx.preference.PreferenceViewHolder
import io.legado.app.R
import io.legado.app.help.config.NativeReviewCardDrafts
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.help.config.NativeReviewCardTemplateImportRequests
import io.legado.app.lib.prefs.EditTextPreference
import io.legado.app.lib.prefs.NameListPreference
import io.legado.app.lib.prefs.Preference
import io.legado.app.lib.prefs.PreferenceCategory
import io.legado.app.lib.prefs.SwitchPreference
import io.legado.app.model.NativeReviewCardTemplate
import io.legado.app.model.NativeReviewCardTypography
import io.legado.app.ui.widget.number.InputNumberDialog
import java.math.BigDecimal

/** Owns Preference construction and listener wiring; editor transactions remain in Fragment. */
internal class NativeReviewCardPreferences(
    private val context: Context,
    private val intent: Intent,
    private val preferenceScreen: PreferenceScreen,
    private val draft: () -> NativeReviewCardDrafts.Draft?,
    private val hasSession: () -> Boolean,
    private val onChanged: (NativeReviewCardDrafts.Draft, Boolean) -> Unit,
    private val onSessionConflict: () -> Unit,
    private val onPendingImport: () -> Unit,
    private val onApply: () -> Unit,
    private val onSourceRules: () -> Unit,
    private val onDiscard: () -> Unit,
    private val onModeChanged: (Boolean, Boolean) -> Unit,
) {
    private var preview: PreviewPreference? = null
    var previewNight = false
    var chapterHasReviews = true
    fun update(value: NativeReviewCardDrafts.Draft) { preview?.value = value }
    fun render() {
        val value = draft() ?: return
        preferenceScreen.removeAll()
        if (!hasSession()) action("草稿会话已更新 · 处理当前输入") { onSessionConflict() }
        if (intent.hasExtra(NativeReviewCardTemplateImportRequests.EXTRA_TOKEN)) {
            action("处理待导入的旧包模板") { onPendingImport() }
        }
        action("应用草稿到正文") { onApply() }
        if (!intent.getStringExtra("sourceUrl").isNullOrBlank()) {
            action("当前书源 · 卡片数据规则（先保留全局草稿）") { onSourceRules() }
        }
        action("放弃全部草稿，恢复已应用值") {
            AlertDialog.Builder(context).setMessage("放弃本页所有未应用修改？")
                .setPositiveButton("放弃草稿") { _, _ -> onDiscard() }
                .setNegativeButton("继续编辑", null).show()
        }
        preferenceScreen.addPreference(Preference(context).apply {
            title = "${if (value.isDirty) "未应用草稿" else "已应用配置"} · 基础版本 ${value.base.revision}"
            summary = "样式来源：${value.value.styleSource}。输入即时更新离线预览；不会保存书源、联网或修改正文。"
            isSelectable = false
        })
        preferenceScreen.addPreference(PreferenceCategory(context).apply { title = "四类显示（互相独立）" })
        NativeReviewCardSettings.TYPES.forEach { type ->
            preferenceScreen.addPreference(SwitchPreference(context).apply {
                title = typeLabel(type)
                isPersistent = false
                isChecked = type in value.value.showTypes
                setOnPreferenceChangeListener { _, new ->
                    val old = requireNotNull(draft())
                    val shown = if (new == true) old.value.showTypes + type else old.value.showTypes - type
                    onChanged(old.copy(value = old.value.copy(showTypes = shown)), false)
                    true
                }
            })
        }
        preferenceScreen.addPreference(SwitchPreference(context).apply {
            title = "旧 SVG 尝试转原生卡片"
            summary = "仅控制旧图片转换；四类显示开关对纯原生卡片仍然有效。"
            isPersistent = false
            isChecked = value.value.convertLegacySvg
            setOnPreferenceChangeListener { _, new ->
                val old = requireNotNull(draft())
                onChanged(old.copy(value = old.value.copy(convertLegacySvg = new == true)), false)
                true
            }
        })
        preferenceScreen.addPreference(NameListPreference(context).apply {
            key = "cardEditorType"
            title = "正在编辑的类型"
            entries = NativeReviewCardSettings.TYPES.map(::typeLabel).toTypedArray()
            entryValues = NativeReviewCardSettings.TYPES.toTypedArray()
            isPersistent = false
            this.value = value.selectedType
            summary = typeLabel(value.selectedType)
            setOnPreferenceChangeListener { _, new ->
                onChanged(requireNotNull(draft()).copy(selectedType = new as String), true)
                true
            }
        })
        preferenceScreen.addPreference(SwitchPreference(context).apply {
            title = "夜间预览（仅本页）"
            summary = "不切换应用主题，不修改草稿或已应用配置"
            isPersistent = false
            isChecked = previewNight
            setOnPreferenceChangeListener { _, new ->
                previewNight = new == true
                preview?.setMode(previewNight, chapterHasReviews)
                onModeChanged(previewNight, chapterHasReviews)
                true
            }
        })
        if (value.selectedType == "chapterSay") {
            preferenceScreen.addPreference(SwitchPreference(context).apply {
                title = "本章说预览包含评论列表"
                summary = "关闭后预览 reviews=[] 的紧凑条"
                isPersistent = false
                isChecked = chapterHasReviews
                setOnPreferenceChangeListener { _, new ->
                    chapterHasReviews = new == true
                    preview?.setMode(previewNight, chapterHasReviews)
                    onModeChanged(previewNight, chapterHasReviews)
                    true
                }
            })
        }
        preview = PreviewPreference(context, value).also {
            it.setMode(previewNight, chapterHasReviews)
            preferenceScreen.addPreference(it)
        }
        preferenceScreen.addPreference(PreferenceCategory(context).apply {
            title = context.getString(R.string.review_card_editor_fields, typeLabel(value.selectedType))
        })
        NativeReviewCardTypography.Item.entries.filter { it.kind == value.selectedType }.forEach { item ->
            ReviewCardNumberField.entries.forEach { field -> number(item, field) }
        }
        action(context.getString(R.string.review_card_editor_restore)) {
            val old = requireNotNull(draft())
            var typography = old.value.typography
            val defaults = NativeReviewCardTypography.Config()
            NativeReviewCardTypography.Item.entries.filter { it.kind == old.selectedType }.forEach {
                typography = typography.withStyle(it, defaults[it])
            }
            onChanged(old.copy(value = old.value.copy(typography = typography)), true)
        }
        preferenceScreen.addPreference(EditTextPreference(context).apply {
            key = "cardEditorTemplate"
            title = "高级卡片模板 JSON"
            summary = if (NativeReviewCardTemplate.parse(value.templateText) == null) "模板无效；原草稿保留，修正后才能应用" else
                context.getString(R.string.review_card_editor_template_summary)
            isPersistent = false
            text = value.templateText
            setOnBindEditTextListener {
                it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                it.filters = arrayOf(InputFilter.LengthFilter(65_536))
                it.minLines = 8
            }
            setOnPreferenceChangeListener { _, new ->
                val old = requireNotNull(draft())
                val raw = new as String
                val parsed = NativeReviewCardTemplate.parse(raw)
                onChanged(old.copy(
                    value = parsed?.let { old.value.withStyle(it, "custom") } ?: old.value,
                    templateText = raw,
                ), false)
                summary = if (parsed == null) "模板无效；草稿保留，请修正" else "模板有效；待应用"
                true
            }
        })
    }

    private fun number(item: NativeReviewCardTypography.Item, field: ReviewCardNumberField) {
        val current = draft() ?: return
        val unit = context.getString(field.unitRes)
        val label = context.getString(R.string.review_card_editor_number_label,
            itemLabel(item.key), context.getString(field.titleRes), unit)
        fun summary(value: Float) = context.getString(R.string.review_card_editor_number_value, value.toString(), unit)
        preferenceScreen.addPreference(Preference(context).apply {
            key = "${item.jsonKey}.${field.key}"
            title = label
            isPersistent = false
            this.summary = summary(field.value(current.value.typography[item]))
            setOnPreferenceClickListener {
                val latest = draft() ?: return@setOnPreferenceClickListener true
                val initial = field.value(latest.value.typography[item])
                InputNumberDialog.decimal(
                    context, minValue = field.minimum, maxValue = field.maximum,
                    step = field.step, decimalPlaces = reviewCardDecimalPlaces(initial), unit = unit,
                ).setTitle(label).setValue(initial).show { number ->
                    if (!field.accepts(number)) return@show
                    // 弹窗打开后草稿可能被重新加载：只在最新草稿上复制目标项的单个字段。
                    val old = draft() ?: return@show
                    val typography = old.value.typography
                    val after = field.update(typography[item], number)
                    onChanged(old.copy(value = old.value.copy(typography = typography.withStyle(item, after))), false)
                    this.summary = summary(number)
                }
                true
            }
        })
    }

    fun action(label: String, click: () -> Unit) = Preference(context).also {
        it.title = label
        it.isPersistent = false
        it.setOnPreferenceClickListener { click(); true }
        preferenceScreen.addPreference(it)
    }

    fun showLoadError(message: String?, retry: () -> Unit, discard: () -> Unit) {
        preferenceScreen.removeAll()
        action("加载失败：${message}；点击重试", retry)
        action("明确放弃损坏草稿后重试") {
            AlertDialog.Builder(context).setMessage("仅删除私有草稿，已应用配置不变。")
                .setPositiveButton("放弃草稿") { _, _ -> discard() }
                .setNegativeButton("返回", null).show()
        }
    }
}

/** UI field metadata keeps all 19 items on the same dialog and changes only one style member. */
internal enum class ReviewCardNumberField(
    val key: String, val titleRes: Int, val unitRes: Int,
    val minimum: Float, val maximum: Float, val step: Float,
) {
    SIZE("size", R.string.review_card_editor_size, R.string.review_card_editor_sp, 1f, 160f, 0.5f),
    LINE_SPACING("spacing", R.string.review_card_editor_line_spacing, R.string.review_card_editor_multiplier, 0.8f, 2f, 0.1f),
    PARAGRAPH_SPACING("paragraphSpacingDp", R.string.review_card_editor_paragraph_spacing, R.string.review_card_editor_dp, 0f, 96f, 1f);

    fun accepts(value: Float): Boolean = value.isFinite() && value in minimum..maximum
    fun value(style: NativeReviewCardTypography.Style): Float = when (this) {
        SIZE -> style.sizeSp
        LINE_SPACING -> style.lineSpacingMultiplier
        PARAGRAPH_SPACING -> style.paragraphSpacingDp
    }
    fun update(style: NativeReviewCardTypography.Style, value: Float): NativeReviewCardTypography.Style {
        require(accepts(value))
        return when (this) {
            SIZE -> style.copy(sizeSp = value)
            LINE_SPACING -> style.copy(lineSpacingMultiplier = value)
            PARAGRAPH_SPACING -> style.copy(paragraphSpacingDp = value)
        }
    }
}

/** Preserve legacy fractional sizes instead of rounding merely because an editor was opened. */
internal fun reviewCardDecimalPlaces(value: Float): Int = if (value.isFinite()) {
    maxOf(2, BigDecimal(value.toString()).stripTrailingZeros().scale())
} else 2

private fun itemLabel(key: String): String = when (key) {
    "label" -> "标签"
    "body" -> "正文"
    "title" -> "标题／作者名"
    "groupIntro" -> "群介绍"
    "groupName" -> "群名称"
    "groupTips" -> "群提示"
    "groupNumber" -> "群号"
    "reply" -> "回复数"
    "footer" -> "底部提示"
    "ribbonBadge" -> "角标"
    "totalCount" -> "评论总数"
    "userName" -> "用户名"
    "time" -> "时间"
    "likes" -> "点赞数"
    else -> key
}

private class PreviewPreference(context: Context, initial: NativeReviewCardDrafts.Draft) : Preference(context) {
    var value = initial
        set(value) { field = value; notifyChanged() }
    private var night = false
    private var chapterHasReviews = true
    fun setMode(night: Boolean, chapterHasReviews: Boolean) {
        this.night = night
        this.chapterHasReviews = chapterHasReviews
        notifyChanged()
    }
    init { layoutResource = R.layout.preference_native_review_card_preview; isSelectable = false; isPersistent = false }
    override fun onBindView(holder: PreferenceViewHolder) {
        super.onBindView(holder)
        holder.itemView.findViewById<NativeReviewCardPreviewView>(R.id.nativeReviewCardPreview).apply {
            setDraft(value)
            setPreviewMode(night, chapterHasReviews)
        }
    }
}
