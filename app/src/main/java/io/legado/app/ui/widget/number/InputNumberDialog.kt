package io.legado.app.ui.widget.number

import android.content.Context
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import io.legado.app.R
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.theme.composeActionShape
import io.legado.app.ui.theme.composePanelShape
import io.legado.app.utils.windowSize
import splitties.systemservices.windowManager
import java.math.BigDecimal
import kotlin.math.roundToInt

/**
 * 整数与小数共用的原生数值输入弹窗，只有合法输入可确认；取消不提交。
 *
 * 原整数构造器及链式 API 保持兼容。小数入口见 [decimal]。
 * @param context 宿主上下文
 * @param maxValue 最大值，必须大于最小值
 * @param minValue 最小值
 * @param step 正整数步长
 */
class InputNumberDialog(
    private val context: Context,
    private val maxValue: Int = Int.MAX_VALUE,
    private val minValue: Int = 0,
    private val step: Int = 1,
) {
    private var title = ""
    private var value = minValue

    init {
        NumberInputState.integer(minValue, maxValue, step, value)
    }

    /** 设置弹窗标题。 */
    fun setTitle(title: String): InputNumberDialog = apply { this.title = title }

    /** 初值按整数范围限幅，不改变合法初值。 */
    fun setValue(value: Int): InputNumberDialog = apply {
        this.value = value.coerceIn(minValue, maxValue)
    }

    /** 仅点击确认或合法输入的键盘完成动作时回调。 */
    fun show(callBack: ((value: Int) -> Unit)?) {
        showNumberInputDialog(
            context, title, NumberInputState.integer(minValue, maxValue, step, value), "",
        ) { callBack?.invoke(it.intValueExact()) }
    }

    companion object {
        /**
         * 创建有限 Float 的小数输入弹窗；步长必须为正，最小值必须小于最大值。
         *
         * @param decimalPlaces 新输入的小数位数（非负）；初值、边界、步长已有更高精度时自动保留。
         * @param unit 输入尾缀及无障碍步进说明的单位，如 sp、dp。
         */
        fun decimal(
            context: Context,
            minValue: Float,
            maxValue: Float,
            step: Float = 0.1f,
            decimalPlaces: Int = 1,
            unit: String = "",
        ): DecimalBuilder = DecimalBuilder(context, minValue, maxValue, step, decimalPlaces, unit)
    }

    /** 小数入口的链式配置；所有值均须有限，不把小数转为 Int。 */
    class DecimalBuilder internal constructor(
        private val context: Context,
        private val minValue: Float,
        private val maxValue: Float,
        private val step: Float,
        private val decimalPlaces: Int,
        private val unit: String,
    ) {
        private var title = ""
        private var value = minValue

        init {
            NumberInputState.decimal(minValue, maxValue, step, decimalPlaces, value)
        }

        /** 设置弹窗标题。 */
        fun setTitle(title: String): DecimalBuilder = apply { this.title = title }

        /** 保留合法初值的 Float 往返精度，越界初值按范围限幅。 */
        fun setValue(value: Float): DecimalBuilder = apply {
            require(value.isFinite()) { "value must be finite" }
            this.value = value.coerceIn(minValue, maxValue)
        }

        /** 取消、返回键和点击外部均不回调。 */
        fun show(callBack: ((value: Float) -> Unit)?) {
            showNumberInputDialog(
                context, title,
                NumberInputState.decimal(minValue, maxValue, step, decimalPlaces, value), unit,
            ) { callBack?.invoke(it.toFloat()) }
        }
    }
}

private fun showNumberInputDialog(
    context: Context,
    title: String,
    numberState: NumberInputState,
    unit: String,
    onConfirm: (BigDecimal) -> Unit,
) {
    // 单个原生窗口承载 Surface，避免 ComponentDialog 内再套 Compose Dialog 的双重遮罩和焦点。
    val dialog = ComponentDialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }
    dialog.setContentView(ComposeView(context).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            LegadoTheme {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical))) {
                    Surface(shape = composePanelShape(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        InputNumberDialogContent(
                            title = title, numberState = numberState, unit = unit,
                            onCancel = { dialog.dismiss() },
                            onConfirm = { dialog.dismiss(); onConfirm(it) },
                        )
                    }
                }
            }
        }
    })
    dialog.setOnShowListener {
        val density = context.resources.displayMetrics.density
        val available = context.windowManager.windowSize.widthPixels -
            (AppDimens.screenPadding.value * 2 * density).roundToInt()
        val width = minOf(available, (AppDimens.numberDialogMaxWidth.value * density).roundToInt())
        dialog.window?.setLayout(width.coerceAtLeast(1), WindowManager.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()
}

@Composable
private fun InputNumberDialogContent(
    title: String,
    numberState: NumberInputState,
    unit: String,
    onCancel: () -> Unit,
    onConfirm: (BigDecimal) -> Unit,
) {
    var inputText by rememberSaveable(numberState.initialText) { mutableStateOf(numberState.initialText) }
    val validValue = numberState.valueOrNull(inputText)
    NumberDialogLayout(
        title = title, confirmEnabled = validValue != null, onCancel = onCancel,
        onConfirm = { numberState.valueOrNull(inputText)?.let(onConfirm) },
    ) {
        NumberInputField(
            numberState = numberState, unit = unit, inputText = inputText,
            onInputChange = { inputText = it },
            onConfirm = { numberState.valueOrNull(inputText)?.let(onConfirm) },
        )
        val range = if (numberState.minimumOnly) {
            stringResource(R.string.number_input_minimum, numberState.minimumText)
        } else {
            stringResource(R.string.number_input_range, numberState.minimumText, numberState.maximumText)
        }
        Text(
            text = if (unit.isBlank()) range else stringResource(R.string.number_input_with_unit, range, unit),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (numberState.isDecimal) Text(
            stringResource(R.string.number_input_precision, numberState.decimalPlaces),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (validValue == null) Text(
            stringResource(R.string.number_input_invalid),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun NumberInputField(
    numberState: NumberInputState,
    unit: String,
    inputText: String,
    onInputChange: (String) -> Unit,
    onConfirm: () -> Unit,
) {
    val decreased = numberState.decrease(inputText)
    val increased = numberState.increase(inputText)
    val stepLabel = if (unit.isBlank()) numberState.stepText else
        stringResource(R.string.number_input_with_unit, numberState.stepText, unit)
    val errorText = stringResource(R.string.number_input_invalid)
    val invalid = numberState.valueOrNull(inputText) == null
    Row(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalButton(
            onClick = { decreased?.let(onInputChange) }, enabled = decreased != null,
            shape = composeActionShape(),
            modifier = Modifier.size(AppDimens.manageActionMinWidth),
            contentPadding = PaddingValues(AppDimens.manageActionSpacing),
        ) { Icon(Icons.Default.Remove, stringResource(R.string.number_input_decrease, stepLabel)) }
        OutlinedTextField(
            value = inputText, onValueChange = onInputChange, singleLine = true, isError = invalid,
            label = { Text(stringResource(R.string.number_input_value)) },
            suffix = if (unit.isBlank()) null else ({ Text(unit) }),
            modifier = Modifier.weight(1f).semantics { if (invalid) error(errorText) },
            textStyle = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (numberState.isDecimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (!invalid) onConfirm() }),
            shape = composeActionShape(),
        )
        FilledTonalButton(
            onClick = { increased?.let(onInputChange) }, enabled = increased != null,
            shape = composeActionShape(),
            modifier = Modifier.size(AppDimens.manageActionMinWidth),
            contentPadding = PaddingValues(AppDimens.manageActionSpacing),
        ) { Icon(Icons.Default.Add, stringResource(R.string.number_input_increase, stepLabel)) }
    }
}

@Composable
private fun NumberDialogLayout(
    title: String,
    confirmEnabled: Boolean,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    // 优先给操作行留空间；长标题/大字体/横屏键盘下，数值区滚动而不是把确定按钮挤出窗口。
    Layout(
        modifier = Modifier.fillMaxWidth(),
        content = {
            Text(
                title, style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }.padding(
                    start = AppDimens.screenPadding, end = AppDimens.screenPadding,
                    top = AppDimens.screenPadding, bottom = AppDimens.manageActionSpacing,
                ),
            )
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(
                    horizontal = AppDimens.screenPadding, vertical = AppDimens.manageActionSpacing,
                ),
                verticalArrangement = Arrangement.spacedBy(AppDimens.manageActionSpacing),
            ) { content() }
            Row(
                Modifier.fillMaxWidth().padding(
                    end = AppDimens.manageActionSpacing, bottom = AppDimens.manageActionSpacing,
                ), horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onCancel, modifier = Modifier.heightIn(min = AppDimens.manageActionMinWidth)) {
                    Text(stringResource(R.string.cancel))
                }
                TextButton(onConfirm, enabled = confirmEnabled,
                    modifier = Modifier.heightIn(min = AppDimens.manageActionMinWidth)) {
                    Text(stringResource(R.string.ok))
                }
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val actions = measurables[2].measure(loose)
        val heading = measurables[0].measure(loose.copy(maxHeight = Constraints.Infinity))
        val headingHeight = if (heading.height + actions.height <= constraints.maxHeight) heading.height else 0
        val body = measurables[1].measure(loose.copy(
            maxHeight = (constraints.maxHeight - headingHeight - actions.height).coerceAtLeast(0),
        ))
        layout(constraints.maxWidth, headingHeight + body.height + actions.height) {
            if (headingHeight > 0) heading.placeRelative(0, 0)
            body.placeRelative(0, headingHeight)
            actions.placeRelative(0, headingHeight + body.height)
        }
    }
}
