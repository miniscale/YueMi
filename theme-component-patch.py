from pathlib import Path
p=Path('app/src/main/java/io/legado/app/help/config/ApplicationThemeManager.kt')
s=p.read_text(encoding='utf-8')
def rep(a,b):
 global s
 assert a in s,a[:150]
 s=s.replace(a,b,1)
rep('        var updatedAt: Long = System.currentTimeMillis(),\n    )','''        var updatedAt: Long = System.currentTimeMillis(),
        var bubble: ApplicationThemeComponents.Bubble? = null,
        var cardStyle: ApplicationThemeComponents.CardStyle? = null,
    )''')
rep('        val version: Int = 1,','        val version: Int = 2,')
rep('        val importNightCover: Boolean = true,\n    )','''        val importNightCover: Boolean = true,
        val importBubble: Boolean = true,
        val importCardStyle: Boolean = true,
    )''')
rep('        context.putPrefBoolean(PreferKey.appThemeImportNightCover, options.importNightCover)','''        context.putPrefBoolean(PreferKey.appThemeImportNightCover, options.importNightCover)
        context.putPrefBoolean("appThemeImportBubble", options.importBubble)
        context.putPrefBoolean("appThemeImportCardStyle", options.importCardStyle)''')
rep('        importNightCover = context.getPrefBoolean(PreferKey.appThemeImportNightCover, true),','''        importNightCover = context.getPrefBoolean(PreferKey.appThemeImportNightCover, true),
        importBubble = context.getPrefBoolean("appThemeImportBubble", true),
        importCardStyle = context.getPrefBoolean("appThemeImportCardStyle", true),''')
rep('                    nightTheme = packageTheme(zip, config.nightTheme, "themes/night"),','''                    nightTheme = packageTheme(zip, config.nightTheme, "themes/night"),
                    bubble = config.bubble?.let { ApplicationThemeComponents.pack(zip, it) },
                    cardStyle = config.cardStyle?.also(ApplicationThemeComponents::validate),''')
rep('        require(data.version == 1)', '        require(data.version in 1..2)')
rep('        val source = sanitize(data.config)','''        // Validate new payloads before any library writes; old native v1 has no such components.
        data.config.cardStyle?.let(ApplicationThemeComponents::validate)
        data.config.bubble?.let { ApplicationThemeComponents.validate(it, requireFiles = false) }
        val source = sanitize(data.config)''')
rep('else TopBarConfig.DEFAULT_DIR_NAME\n        val nightTop', 'else ""\n        val nightTop')
rep('else TopBarConfig.DEFAULT_DIR_NAME\n        val dayBottom', 'else ""\n        val dayBottom')
rep('                dayTheme = dayTheme,\n                nightTheme = nightTheme,','''                dayTheme = dayTheme.takeIf { importDayTheme },
                nightTheme = nightTheme.takeIf { importNightTheme },
                bubble = if (options?.importBubble != false) source.bubble?.let { ApplicationThemeComponents.unpack(zip, temp, it) } else null,
                cardStyle = source.cardStyle.takeIf { options?.importCardStyle != false },''')
rep('            dayTopBarDir = if (options.importDayTopBar) config.dayTopBarDir else TopBarConfig.DEFAULT_DIR_NAME,','''            dayTheme = config.dayTheme.takeIf { options.importDayTheme },
            nightTheme = config.nightTheme.takeIf { options.importNightTheme },
            bubble = config.bubble.takeIf { options.importBubble },
            cardStyle = config.cardStyle.takeIf { options.importCardStyle },
            dayTopBarDir = if (options.importDayTopBar) config.dayTopBarDir else "",''')
rep('            nightTopBarDir = if (options.importNightTopBar) config.nightTopBarDir else TopBarConfig.DEFAULT_DIR_NAME,','            nightTopBarDir = if (options.importNightTopBar) config.nightTopBarDir else "",')
rep('            nightCoverGroupId = selectedCoverGroupId(context, true),','''            nightCoverGroupId = selectedCoverGroupId(context, true),
            bubble = ApplicationThemeComponents.captureBubble(),
            cardStyle = ApplicationThemeComponents.captureCard(),''')
start=s.index('    fun apply(context: Context, config: Config) {')
end=s.index('    /** 生成配置摘要文本',start)
s=s[:start]+'''    enum class DraftDecision { CANCEL, KEEP_DRAFT, DISCARD_DRAFT }

    /** 选中且存在才 Set；缺失与未选均 Keep。草稿/CAS 冲突在任何外观写入之前处理。 */
    fun apply(
        context: Context,
        config: Config,
        options: ImportOptions = ImportOptions(),
        draftDecision: DraftDecision = DraftDecision.CANCEL,
        resetBubble: Boolean = false,
        resetCardStyle: Boolean = false,
        expectedCardRevision: Long = NativeReviewCardSettings.current().revision,
    ) {
        var selected = stripComponents(config, options)
        val hasCard = selected.cardStyle != null || resetCardStyle
        if (hasCard && NativeReviewCardDrafts.hasDraft()) {
            when (draftDecision) {
                DraftDecision.CANCEL -> error("卡片存在未保存草稿，请先选择保留或丢弃")
                DraftDecision.KEEP_DRAFT -> selected = selected.copy(cardStyle = null)
                DraftDecision.DISCARD_DRAFT -> Unit
            }
        }
        val applyCard = hasCard && !(NativeReviewCardDrafts.hasDraft() && draftDecision == DraftDecision.KEEP_DRAFT)
        validateForApply(context, selected)
        selected.bubble?.let(ApplicationThemeComponents::validate)
        selected.cardStyle?.let(ApplicationThemeComponents::validate)
        // CAS must run first, so a stale card editor cannot cause a partially applied ordinary theme.
        if (applyCard) {
            val template = if (resetCardStyle) NativeReviewCardTemplate.Config()
                else requireNotNull(NativeReviewCardTemplate.parse(requireNotNull(selected.cardStyle).template))
            val source = if (resetCardStyle) "builtin" else requireNotNull(selected.cardStyle).source
            when (val result = NativeReviewCardSettings.applyStyle(expectedCardRevision, template, source)) {
                is NativeReviewCardSettings.ApplyResult.Success -> if (draftDecision == DraftDecision.DISCARD_DRAFT) NativeReviewCardDrafts.discard()
                is NativeReviewCardSettings.ApplyResult.Conflict -> error("卡片设置已变化，请重新确认应用")
                is NativeReviewCardSettings.ApplyResult.Failure -> error(result.message)
            }
        }
        if (resetBubble) BubblePackageManager.apply(BubblePackageManager.builtinEntry())
        else selected.bubble?.let(ApplicationThemeComponents::apply)
        val wasNight = AppConfig.isNightTheme
        selected.dayTheme?.let { ThemeConfig.applyConfig(context, it.copy(isNightTheme = false), applyNow = false) }
        selected.nightTheme?.let { ThemeConfig.applyConfig(context, it.copy(isNightTheme = true), applyNow = false) }
        if (selected.dayTopBarDir.isNotBlank()) applyTopBar(context, false, selected.dayTopBarDir)
        if (selected.nightTopBarDir.isNotBlank()) applyTopBar(context, true, selected.nightTopBarDir)
        selected.dayBottomBarId?.let { applyBottomBar(context, false, it) }
        selected.nightBottomBarId?.let { applyBottomBar(context, true, it) }
        // null is Keep, never an implicit cover reset.
        selected.dayCoverGroupId?.let { CoverGalleryRepository().setSelectedGroup(false, it) }
        selected.nightCoverGroupId?.let { CoverGalleryRepository().setSelectedGroup(true, it) }
        if (selected.dayTheme != null || selected.nightTheme != null) {
            AppConfig.isNightTheme = wasNight
            ThemeConfig.applyDayNight(context)
        }
        context.putPrefString(currentIdKey, config.id)
        if (selected.dayTopBarDir.isNotBlank() || selected.nightTopBarDir.isNotBlank()) postEvent(EventBus.TOP_BAR_CHANGED, wasNight)
        if (selected.dayBottomBarId != null || selected.nightBottomBarId != null) postEvent(EventBus.NAVIGATION_BAR_CHANGED, wasNight)
        postEvent(EventBus.BOOKSHELF_REFRESH, "")
    }

'''+s[end:]
rep('            updatedAt = runCatching { source.updatedAt }.getOrDefault(System.currentTimeMillis()),','''            updatedAt = runCatching { source.updatedAt }.getOrDefault(System.currentTimeMillis()),
            bubble = source.bubble,
            cardStyle = source.cardStyle,
''')
# Re-capture actual new components even when ordinary components match the current theme ID.
rep('        return exportConfig(context, current, format)','''        return exportConfig(context, current.copy(
            bubble = ApplicationThemeComponents.captureBubble(),
            cardStyle = ApplicationThemeComponents.captureCard(),
        ), format)''')
# Pure JSON must not retain untrusted device file references for new resources.
rep('        return addImported(stripComponents(imported, options))','''        imported.cardStyle?.let(ApplicationThemeComponents::validate)
        imported.bubble?.let {
            require(it.assets.isEmpty()) { "有资源的气泡组件请使用 ZIP 导入" }
            ApplicationThemeComponents.validate(it)
        }
        return addImported(stripComponents(imported, options))''')
# Isolate native import from active library entries: never update a referenced component in place.
rep('        val existingEntry = TopBarConfig.loadEntries(appCtx, isNight)\n            .firstOrNull { it.config.name == source.name.trim() }','        val existingEntry: TopBarConfig.Entry? = null')
# Unknown TopBar Entry type avoid explicit declaration.
s=s.replace('        val existingEntry: TopBarConfig.Entry? = null','        val existingEntry = TopBarConfig.loadEntries(appCtx, isNight).firstOrNull { false }')
rep('        val existingIndex = existing.indexOfFirst { it.isNight == isNight && it.name == packaged.name.trim() && !it.isBuiltin }','        val existingIndex = -1')
rep('        val existingGroup = repository.allGroupsWithImages().firstOrNull { it.group.name == baseName }','        val existingGroup = repository.allGroupsWithImages().firstOrNull { false }')
p.write_text(s,encoding='utf-8',newline='\n')
