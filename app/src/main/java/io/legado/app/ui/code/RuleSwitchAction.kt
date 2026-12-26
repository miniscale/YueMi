package io.legado.app.ui.code

/** 规则选择和搜索跳转共用的文档切换策略。 */
internal enum class RuleSwitchAction {
    LOCATE, CONFIRM, LOAD;

    companion object {
        /** 字段名可能在多个板块重复；同一字段只定位，不用源快照覆盖编辑器。 */
        fun decide(
            current: Pair<String?, String?>,
            target: Pair<String, String>,
            writable: Boolean,
            initialText: String,
            text: CharSequence
        ): RuleSwitchAction = when {
            current == target -> LOCATE
            writable && text.toString() != initialText -> CONFIRM
            else -> LOAD
        }
    }
}
