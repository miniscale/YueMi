package io.legado.app.help.config

/** 操作主题独立组件时的显式三态：缺失或未选只能 Keep，Reset 必须由用户明确产生。 */
sealed interface ThemeComponentOperation<out T> {
    data object Keep : ThemeComponentOperation<Nothing>
    data class Set<T>(val value: T) : ThemeComponentOperation<T>
    data object Reset : ThemeComponentOperation<Nothing>

    companion object {
        /** 仅在已选中且载荷非空时生成 Set，其余情况保留现值；此入口不会生成 Reset。 */
        fun <T> select(value: T?, selected: Boolean): ThemeComponentOperation<T> =
            if (selected && value != null) Set(value) else Keep
    }
}
