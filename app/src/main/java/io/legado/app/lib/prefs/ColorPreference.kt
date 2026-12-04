package io.legado.app.lib.prefs

import android.content.Context
import android.content.ContextWrapper
import android.content.res.TypedArray
import android.graphics.Color
import android.os.Bundle
import android.util.AttributeSet
import androidx.annotation.ColorInt
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import androidx.preference.PreferenceViewHolder
import com.jaredrummler.android.colorpicker.*
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyTint

@Suppress("MemberVisibilityCanBePrivate", "unused")
class ColorPreference(context: Context, attrs: AttributeSet) : Preference(context, attrs),
    ColorPickerDialogListener {

    var onSaveColor: ((color: Int) -> Boolean)? = null

    private val sizeNormal = 0
    private val sizeLarge = 1

    private var onShowDialogListener: OnShowDialogListener? = null
    private var mColor = Color.BLACK
    private var showDialog: Boolean = false

    @ColorPickerDialog.DialogType
    private var dialogType: Int = 0
    private var colorShape: Int = 0
    private var allowPresets: Boolean = false
    private var allowCustom: Boolean = false
    private var showAlphaSlider: Boolean = false
    private var showColorShades: Boolean = false
    private var previewSize: Int = 0
    private var presets: IntArray? = null
    private var dialogTitle: Int = 0

    init {
        isPersistent = true
        layoutResource = io.legado.app.R.layout.view_preference

        val a = context.obtainStyledAttributes(attrs, R.styleable.ColorPreference)
        showDialog = a.getBoolean(R.styleable.ColorPreference_cpv_showDialog, true)

        dialogType =
            a.getInt(R.styleable.ColorPreference_cpv_dialogType, ColorPickerDialog.TYPE_PRESETS)
        colorShape = a.getInt(R.styleable.ColorPreference_cpv_colorShape, ColorShape.CIRCLE)
        allowPresets = a.getBoolean(R.styleable.ColorPreference_cpv_allowPresets, true)
        allowCustom = a.getBoolean(R.styleable.ColorPreference_cpv_allowCustom, true)
        showAlphaSlider = a.getBoolean(R.styleable.ColorPreference_cpv_showAlphaSlider, false)
        showColorShades = a.getBoolean(R.styleable.ColorPreference_cpv_showColorShades, true)
        previewSize = a.getInt(R.styleable.ColorPreference_cpv_previewSize, sizeNormal)
        val presetsResId = a.getResourceId(R.styleable.ColorPreference_cpv_colorPresets, 0)
        dialogTitle =
            a.getResourceId(R.styleable.ColorPreference_cpv_dialogTitle, R.string.cpv_default_title)
        presets = if (presetsResId != 0) {
            context.resources.getIntArray(presetsResId)
        } else {
            ColorPickerDialog.MATERIAL_COLORS
        }
        widgetLayoutResource = if (colorShape == ColorShape.CIRCLE) {
            if (previewSize == sizeLarge) R.layout.cpv_preference_circle_large else R.layout.cpv_preference_circle
        } else {
            if (previewSize == sizeLarge) R.layout.cpv_preference_square_large else R.layout.cpv_preference_square
        }
        a.recycle()
    }

    override fun onClick() {
        super.onClick()
        if (onShowDialogListener != null) {
            onShowDialogListener!!.onShowColorPickerDialog(title as String, mColor)
        } else if (showDialog) {
            val dialog = ColorPickerDialogCompat.newBuilder()
                .setDialogType(dialogType)
                .setDialogTitle(dialogTitle)
                .setColorShape(colorShape)
                .setPresets(presets!!)
                .setAllowPresets(allowPresets)
                .setAllowCustom(allowCustom)
                .setShowAlphaSlider(showAlphaSlider)
                .setShowColorShades(showColorShades)
                .setColor(mColor)
                .create()
            dialog.setColorPickerDialogListener(this)
            getActivity().supportFragmentManager
                .beginTransaction()
                .add(dialog, getFragmentTag())
                .commitAllowingStateLoss()
        }
    }

    private fun getActivity(): FragmentActivity {
        val context = context
        if (context is FragmentActivity) {
            return context
        } else if (context is ContextWrapper) {
            val baseContext = context.baseContext
            if (baseContext is FragmentActivity) {
                return baseContext
            }
        }
        throw IllegalStateException("Error getting activity from context")
    }

    override fun onAttached() {
        super.onAttached()
        if (showDialog) {
            val fragment =
                getActivity().supportFragmentManager.findFragmentByTag(getFragmentTag()) as ColorPickerDialog?
            fragment?.setColorPickerDialogListener(this)
        }
    }

    override fun onBindView(holder: PreferenceViewHolder) {
        val v = bindView<ColorPanelView>(
            context, holder, icon, title, summary, widgetLayoutResource,
            R.id.cpv_preference_preview_color_panel, 30, 30
        )
        if (v is ColorPanelView) {
            v.color = mColor
        }
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        super.onSetInitialValue(defaultValue)
        if (defaultValue is Int) {
            mColor = if (!showAlphaSlider) ColorUtils.withAlpha(defaultValue, 1f) else defaultValue
            persistInt(mColor)
        } else {
            mColor = getPersistedInt(-0x1000000)
        }
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any {
        return a.getInteger(index, Color.BLACK)
    }

    override fun onColorSelected(dialogId: Int, @ColorInt color: Int) {
        //返回值为true时说明已经处理过,不再处理
        if (onSaveColor?.invoke(color) == true) {
            return
        }
        saveValue(color)
    }

    override fun onDialogDismissed(dialogId: Int) {
        // 无需处理
    }

    /**
     * 设置新颜色
     *
     * @param color 新选中的颜色
     */
    fun saveValue(@ColorInt color: Int) {
        mColor = if (showAlphaSlider) color else ColorUtils.withAlpha(color, 1f)
        persistInt(mColor)
        notifyChanged()
        callChangeListener(color)
    }

    /**
     * 获取将在 [ColorPickerDialog] 中显示的颜色。
     *
     * @return 颜色整数值数组
     */
    fun getPresets(): IntArray? {
        return presets
    }

    /**
     * 设置 [ColorPickerDialog] 中显示的颜色。
     *
     * @param presets 颜色整数值数组
     */
    fun setPresets(presets: IntArray) {
        this.presets = presets
    }

    /**
     * 用于显示 [ColorPickerDialog] 的监听器。
     * 用户选定颜色后调用 [.saveValue]。
     * 设置此监听器后，由调用方负责显示对话框。
     *
     * @param listener 负责显示对话框的监听器
     */
    fun setOnShowDialogListener(listener: OnShowDialogListener) {
        onShowDialogListener = listener
    }

    /**
     * [ColorPickerDialog] 使用的标签。
     *
     * @return 对话框标签
     */
    fun getFragmentTag(): String {
        return "color_$key"
    }

    interface OnShowDialogListener {

        fun onShowColorPickerDialog(title: String, currentColor: Int)
    }


    internal class ColorPickerDialogCompat : ColorPickerDialog() {

        override fun onStart() {
            super.onStart()
            val alertDialog = dialog as? AlertDialog
            alertDialog?.applyTint()
        }


        companion object {
            fun newBuilder(): Builder {
                return Builder()
            }

            private const val ARG_ID = "id"
            private const val ARG_TYPE = "dialogType"
            private const val ARG_COLOR = "color"
            private const val ARG_ALPHA = "alpha"
            private const val ARG_PRESETS = "presets"
            private const val ARG_ALLOW_PRESETS = "allowPresets"
            private const val ARG_ALLOW_CUSTOM = "allowCustom"
            private const val ARG_DIALOG_TITLE = "dialogTitle"
            private const val ARG_SHOW_COLOR_SHADES = "showColorShades"
            private const val ARG_COLOR_SHAPE = "colorShape"
            private const val ARG_PRESETS_BUTTON_TEXT = "presetsButtonText"
            private const val ARG_CUSTOM_BUTTON_TEXT = "customButtonText"
            private const val ARG_SELECTED_BUTTON_TEXT = "selectedButtonText"
        }

        class Builder internal constructor() {

            internal var colorPickerDialogListener: ColorPickerDialogListener? = null

            @StringRes
            internal var dialogTitle = R.string.cpv_default_title

            @StringRes
            internal var presetsButtonText = R.string.cpv_presets

            @StringRes
            internal var customButtonText = R.string.cpv_custom

            @StringRes
            internal var selectedButtonText = R.string.cpv_select

            @DialogType
            internal var dialogType = TYPE_PRESETS
            internal var presets = MATERIAL_COLORS

            @ColorInt
            internal var color = Color.BLACK
            internal var dialogId = 0
            internal var showAlphaSlider = false
            internal var allowPresets = true
            internal var allowCustom = true
            internal var showColorShades = true

            @ColorShape
            internal var colorShape = ColorShape.CIRCLE

            /**
             * 设置对话框标题的字符串资源 ID
             *
             * @param dialogTitle 对话框标题使用的字符串资源
             * @return 当前构建器，便于链式调用
             */
            fun setDialogTitle(@StringRes dialogTitle: Int): Builder {
                this.dialogTitle = dialogTitle
                return this
            }

            /**
             * 设置确认选择按钮文字的字符串资源 ID
             *
             * @param selectedButtonText 确认选择按钮文字使用的字符串资源
             * @return 当前构建器，便于链式调用
             */
            fun setSelectedButtonText(@StringRes selectedButtonText: Int): Builder {
                this.selectedButtonText = selectedButtonText
                return this
            }

            /**
             * 设置预设颜色按钮文字的字符串资源 ID
             *
             * @param presetsButtonText 预设颜色按钮文字使用的字符串资源
             * @return 当前构建器，便于链式调用
             */
            fun setPresetsButtonText(@StringRes presetsButtonText: Int): Builder {
                this.presetsButtonText = presetsButtonText
                return this
            }

            /**
             * 设置自定义颜色按钮文字的字符串资源 ID
             *
             * @param customButtonText 自定义颜色按钮文字使用的字符串资源
             * @return 当前构建器，便于链式调用
             */
            fun setCustomButtonText(@StringRes customButtonText: Int): Builder {
                this.customButtonText = customButtonText
                return this
            }

            /**
             * 设置要显示的对话框视图。
             *
             * @param dialogType [ColorPickerDialog.TYPE_CUSTOM] 或 [ColorPickerDialog.TYPE_PRESETS]。
             * @return 当前构建器，便于链式调用
             */
            fun setDialogType(@DialogType dialogType: Int): Builder {
                this.dialogType = dialogType
                return this
            }

            /**
             * 设置预设颜色
             *
             * @param presets 颜色整数值数组。
             * @return 当前构建器，便于链式调用
             */
            fun setPresets(presets: IntArray): Builder {
                this.presets = presets
                return this
            }

            /**
             * 设置初始颜色
             *
             * @param color 颜色选择器的默认颜色
             * @return 当前构建器，便于链式调用
             */
            fun setColor(color: Int): Builder {
                this.color = color
                return this
            }

            /**
             * 设置回调使用的对话框 ID
             *
             * @param dialogId 回传给 [ColorPickerDialogListener] 的 ID。
             * @return 当前构建器，便于链式调用
             */
            fun setDialogId(dialogId: Int): Builder {
                this.dialogId = dialogId
                return this
            }

            /**
             * 显示透明度滑块
             *
             * @param showAlphaSlider `true` 表示显示透明度滑块。
             * @return 当前构建器，便于链式调用
             */
            fun setShowAlphaSlider(showAlphaSlider: Boolean): Builder {
                this.showAlphaSlider = showAlphaSlider
                return this
            }

            /**
             * 显示或隐藏用于选择预设颜色的中立按钮。
             *
             * @param allowPresets `false` 表示不显示预设颜色按钮。
             * @return 当前构建器，便于链式调用
             */
            fun setAllowPresets(allowPresets: Boolean): Builder {
                this.allowPresets = allowPresets
                return this
            }

            /**
             * 显示或隐藏用于选择自定义颜色的中立按钮。
             *
             * @param allowCustom `false` 表示不显示自定义颜色按钮。
             * @return 当前构建器，便于链式调用
             */
            fun setAllowCustom(allowCustom: Boolean): Builder {
                this.allowCustom = allowCustom
                return this
            }

            /**
             * 显示或隐藏预设颜色选择器中的深浅色阶
             *
             * @param showColorShades `false` 表示隐藏深浅色阶。
             * @return 当前构建器，便于链式调用
             */
            fun setShowColorShades(showColorShades: Boolean): Builder {
                this.showColorShades = showColorShades
                return this
            }

            /**
             * 设置颜色面板视图的形状。
             *
             * @param colorShape [ColorShape.CIRCLE] 或 [ColorShape.SQUARE]。
             * @return 当前构建器，便于链式调用
             */
            fun setColorShape(colorShape: Int): Builder {
                this.colorShape = colorShape
                return this
            }

            /**
             * 创建 [ColorPickerDialog] 实例。
             *
             * @return 新的 [ColorPickerDialog]。
             * @see .show
             */
            fun create(): ColorPickerDialog {
                val dialog =
                    ColorPickerDialogCompat()
                val args = Bundle()
                args.putInt(ARG_ID, dialogId)
                args.putInt(ARG_TYPE, dialogType)
                args.putInt(ARG_COLOR, color)
                args.putIntArray(ARG_PRESETS, presets)
                args.putBoolean(ARG_ALPHA, showAlphaSlider)
                args.putBoolean(ARG_ALLOW_CUSTOM, allowCustom)
                args.putBoolean(ARG_ALLOW_PRESETS, allowPresets)
                args.putInt(ARG_DIALOG_TITLE, dialogTitle)
                args.putBoolean(ARG_SHOW_COLOR_SHADES, showColorShades)
                args.putInt(ARG_COLOR_SHAPE, colorShape)
                args.putInt(ARG_PRESETS_BUTTON_TEXT, presetsButtonText)
                args.putInt(ARG_CUSTOM_BUTTON_TEXT, customButtonText)
                args.putInt(ARG_SELECTED_BUTTON_TEXT, selectedButtonText)
                dialog.arguments = args
                return dialog
            }

        }

    }
}
