package io.legado.app.ui.widget.number

import java.math.BigDecimal

/**
 * 数值输入的纯校验与步进规则，不保存上一次合法值，避免无效文本意外提交旧值。
 *
 * 小数运算从 Float 的可往返十进制表示开始；已有初值、边界和步长的精度高于配置时，
 * 自动保留该精度，打开后直接确认或步进都不会先截断历史设置。
 */
internal class NumberInputState private constructor(
    private val minimum: BigDecimal,
    private val maximum: BigDecimal,
    private val step: BigDecimal,
    val isDecimal: Boolean,
    requestedDecimalPlaces: Int,
    initialValue: BigDecimal,
) {
    private val initial = initialValue.coerceIn(minimum, maximum)
    val decimalPlaces: Int = if (isDecimal) {
        maxOf(requestedDecimalPlaces, precision(minimum), precision(maximum), precision(step), precision(initial))
    } else {
        0
    }
    val initialText: String = format(initial)
    val minimumText: String = format(minimum)
    val maximumText: String = format(maximum)
    val stepText: String = format(step)
    val minimumOnly: Boolean = !isDecimal && maximum == Int.MAX_VALUE.toBigDecimal()

    /** 空值、未完成输入、越界或超精度文本都没有可提交值，不做静默限幅或舍入。 */
    fun valueOrNull(input: String): BigDecimal? {
        val normalized = input.trim().let { if (isDecimal) it.replace(',', '.') else it }
        val pattern = if (isDecimal) decimalPattern else integerPattern
        if (!pattern.matches(normalized)) return null
        val parsed = normalized.toBigDecimalOrNull() ?: return null
        if (parsed < minimum || parsed > maximum) return null
        if (parsed.stripTrailingZeros().scale() > decimalPlaces) return null
        return parsed
    }

    fun decrease(input: String): String? = move(input, increase = false)

    fun increase(input: String): String? = move(input, increase = true)

    private fun move(input: String, increase: Boolean): String? {
        val current = valueOrNull(input) ?: return null
        val next = (if (increase) current + step else current - step).coerceIn(minimum, maximum)
        return if (next.compareTo(current) == 0) null else format(next)
    }

    companion object {
        private val integerPattern = Regex("[+-]?[0-9]+")
        private val decimalPattern = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")

        fun integer(minValue: Int, maxValue: Int, step: Int, initialValue: Int): NumberInputState {
            require(maxValue > minValue) { "maxValue must be greater than minValue" }
            require(step > 0) { "step must be positive" }
            return NumberInputState(
                minValue.toBigDecimal(), maxValue.toBigDecimal(), step.toBigDecimal(),
                isDecimal = false, requestedDecimalPlaces = 0, initialValue.toBigDecimal(),
            )
        }

        fun decimal(
            minValue: Float,
            maxValue: Float,
            step: Float,
            decimalPlaces: Int,
            initialValue: Float,
        ): NumberInputState {
            require(minValue.isFinite() && maxValue.isFinite() && initialValue.isFinite()) {
                "values must be finite"
            }
            require(maxValue > minValue) { "maxValue must be greater than minValue" }
            require(step.isFinite() && step > 0f) { "step must be finite and positive" }
            require(decimalPlaces >= 0) { "decimalPlaces must not be negative" }
            return NumberInputState(
                minValue.toString().toBigDecimal(), maxValue.toString().toBigDecimal(),
                step.toString().toBigDecimal(), isDecimal = true,
                requestedDecimalPlaces = decimalPlaces, initialValue.toString().toBigDecimal(),
            )
        }

        private fun precision(value: BigDecimal): Int = value.stripTrailingZeros().scale().coerceAtLeast(0)

        private fun format(value: BigDecimal): String = value.stripTrailingZeros().toPlainString()
    }
}
