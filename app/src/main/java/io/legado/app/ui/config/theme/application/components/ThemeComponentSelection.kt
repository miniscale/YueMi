package io.legado.app.ui.config.theme.application.components

import io.legado.app.help.config.ApplicationThemeManager

/** 阅读组件的应用意图：KEEP 保持现状，SET 使用所选组件，RESET 显式恢复内置样式。 */
enum class ThemeReaderAction { KEEP, SET, RESET }

/** 导入与应用共用组件选择；字号、行距、显示种类和 SVG 转换从不属于主题组件。 */
data class ThemeComponentSelection(
    val dayTheme: Boolean = true,
    val nightTheme: Boolean = true,
    val dayTopBar: Boolean = true,
    val nightTopBar: Boolean = true,
    val dayBottomBar: Boolean = true,
    val nightBottomBar: Boolean = true,
    val dayCover: Boolean = true,
    val nightCover: Boolean = true,
    val bubble: ThemeReaderAction = ThemeReaderAction.SET,
    val cardStyle: ThemeReaderAction = ThemeReaderAction.SET,
) {
    /**
     * 判断是否需要卡片草稿冲突检查：KEEP 不写入，SET 仅在组件存在时写入，RESET 始终需要。
     * 因而旧主题缺少卡片组件且选择 SET 时，不会触发草稿冲突检查。
     */
    fun requestsCardStyle(hasComponent: Boolean): Boolean = when (cardStyle) {
        ThemeReaderAction.KEEP -> false
        ThemeReaderAction.SET -> hasComponent
        ThemeReaderAction.RESET -> true
    }

    companion object {
        fun onlyCardStyle() = ThemeComponentSelection(
            dayTheme = false, nightTheme = false,
            dayTopBar = false, nightTopBar = false,
            dayBottomBar = false, nightBottomBar = false,
            dayCover = false, nightCover = false,
            bubble = ThemeReaderAction.KEEP, cardStyle = ThemeReaderAction.SET,
        )
    }
}

/** 仅将 SET 映射为导入选中；RESET 由应用流程另传显式重置标志。 */
internal fun ThemeComponentSelection.toImportOptions() = ApplicationThemeManager.ImportOptions(
    importDayTheme = dayTheme,
    importNightTheme = nightTheme,
    importDayTopBar = dayTopBar,
    importNightTopBar = nightTopBar,
    importDayBottomBar = dayBottomBar,
    importNightBottomBar = nightBottomBar,
    importDayCover = dayCover,
    importNightCover = nightCover,
    importBubble = bubble == ThemeReaderAction.SET,
    importCardStyle = cardStyle == ThemeReaderAction.SET,
)

internal fun ThemeComponentSelection.toDeleteOptions() = ApplicationThemeManager.DeleteOptions(
    deleteDayTheme = dayTheme,
    deleteNightTheme = nightTheme,
    deleteDayTopBar = dayTopBar,
    deleteNightTopBar = nightTopBar,
    deleteDayBottomBar = dayBottomBar,
    deleteNightBottomBar = nightBottomBar,
    deleteDayCover = dayCover,
    deleteNightCover = nightCover,
)

internal fun ApplicationThemeManager.ImportOptions.toSelection() = ThemeComponentSelection(
    dayTheme = importDayTheme,
    nightTheme = importNightTheme,
    dayTopBar = importDayTopBar,
    nightTopBar = importNightTopBar,
    dayBottomBar = importDayBottomBar,
    nightBottomBar = importNightBottomBar,
    dayCover = importDayCover,
    nightCover = importNightCover,
    bubble = if (importBubble) ThemeReaderAction.SET else ThemeReaderAction.KEEP,
    cardStyle = if (importCardStyle) ThemeReaderAction.SET else ThemeReaderAction.KEEP,
)

internal fun ApplicationThemeManager.DeleteOptions.toSelection() = ThemeComponentSelection(
    dayTheme = deleteDayTheme,
    nightTheme = deleteNightTheme,
    dayTopBar = deleteDayTopBar,
    nightTopBar = deleteNightTopBar,
    dayBottomBar = deleteDayBottomBar,
    nightBottomBar = deleteNightBottomBar,
    dayCover = deleteDayCover,
    nightCover = deleteNightCover,
    bubble = ThemeReaderAction.KEEP,
    cardStyle = ThemeReaderAction.KEEP,
)
