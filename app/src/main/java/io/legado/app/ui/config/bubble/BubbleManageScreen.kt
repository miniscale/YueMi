package io.legado.app.ui.config.bubble

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.ui.theme.AppDimens
import androidx.lifecycle.repeatOnLifecycle
import io.legado.app.R
import io.legado.app.help.config.BubblePackageManager
import io.legado.app.ui.config.bubble.components.BubbleEditCallbacks
import io.legado.app.ui.config.bubble.components.BubbleEditDialog
import io.legado.app.ui.config.bubble.components.BubblePreview
import io.legado.app.ui.config.widget.ConfigActionButton
import io.legado.app.ui.config.widget.ConfigActionIconMenu
import io.legado.app.ui.config.widget.ConfigAddBottomBar
import io.legado.app.ui.config.widget.ConfigDialogRow
import io.legado.app.ui.config.widget.ConfigSliderDialog
import io.legado.app.ui.config.widget.ConfigItemMoreButton
import io.legado.app.ui.config.widget.ConfigManageCard
import io.legado.app.ui.config.widget.ConfigManageScaffold
import io.legado.app.ui.config.widget.ConfigManageState
import io.legado.app.ui.config.widget.ConfigMenuItem
import io.legado.app.ui.config.widget.ConfigMultiSelectTextAction
import io.legado.app.ui.config.widget.ConfigUrlImportDialog
import io.legado.app.ui.config.widget.rememberConfigManageState
import io.legado.app.ui.widget.components.VerticalScrollbar
import io.legado.app.ui.widget.components.navigationBarBottomInset
import io.legado.app.ui.widget.components.dialog.AppConfirmDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import io.legado.app.help.config.AppConfig
/** 气泡管理页的对外回调。 */
data class BubbleManageActions(
    val onBackClick: () -> Unit = {},
    val onToast: (Int) -> Unit = {},
    val onToastMsg: (String) -> Unit = {},
    val onShareJson: (String) -> Unit = {},
    val onExportZip: (java.io.File) -> Unit = {},
    val onPickZip: () -> Unit = {},
    val onPickColor: (target: Int, current: String) -> Unit = { _, _ -> },
    val onEditSvg: (String) -> Unit = {},
    val onEditAudioBadgeSvg: (String?) -> Unit = {},
    val onEditNativeReviewTemplate: (String?) -> Unit = {},
    val onHelp: () -> Unit = {},
    val onReaderConfigChanged: () -> Unit = {},
)

/**
 * 气泡管理页。
 *
 * 气泡包本身不分日夜（一套模板同时提供日/夜配色），因此没有日/夜 Tab，
 * 使用不带 Tab 的管理外壳；长按多选与「更多」置顶与其他管理页保持一致。
 */
@Composable
fun BubbleManageScreen(
    viewModel: BubbleManageViewModel,
    actions: BubbleManageActions,
    modifier: Modifier = Modifier,
) {
    val state = rememberConfigManageState()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val activeDirName by viewModel.activeDirName.collectAsStateWithLifecycle()
    val draft by viewModel.draft.collectAsStateWithLifecycle()
    val urlHistory by viewModel.urlHistory.collectAsStateWithLifecycle()
    val nativeCardsEnabled by viewModel.nativeReviewCardEnabled.collectAsStateWithLifecycle()
    val nativeCardTextSize by viewModel.nativeReviewCardTextSize.collectAsStateWithLifecycle()
    val showNativeCardTextSizeDialog by viewModel.showNativeReviewCardTextSizeDialog.collectAsStateWithLifecycle()
    val nativeCardTextSizeFormat = stringResource(R.string.native_review_card_text_size_value)
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingDelete by remember { mutableStateOf<List<BubblePackageManager.Entry>>(emptyList()) }
    var showUrlDialog by remember { mutableStateOf(false) }
// 两个开关的状态：以 AppConfig 为数据源，Compose 侧只做一次初值读取
    var forceSoftwareBubble by remember {
        mutableStateOf(AppConfig.forceSoftwareParagraphBubble)
    }
    var dpProtocolEnabled by remember {
        mutableStateOf(AppConfig.dpProtocolEnabled)
    }
    LaunchedEffect(Unit) { viewModel.load() }

    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.events.collect { event ->
                when (event) {
                    BubbleEvent.ReaderConfigChanged -> actions.onReaderConfigChanged()
                    is BubbleEvent.Toast -> actions.onToast(event.resId)
                    is BubbleEvent.ToastMsg -> actions.onToastMsg(event.msg)
                    is BubbleEvent.ShareJson -> actions.onShareJson(event.json)
                    is BubbleEvent.ExportZip -> actions.onExportZip(event.file)
                }
            }
        }
    }

    val visibleKeys = remember(items) { items.map { it.dirName } }

    ConfigManageScaffold(
        title = stringResource(R.string.bubble_manage),
        isMultiSelectMode = state.isMultiSelectMode,
        selectedCount = state.selectedCount,
        onBackClick = actions.onBackClick,
        onExitMultiSelect = state::exitMultiSelect,
        modifier = modifier,
        actions = {
            ConfigActionIconMenu(
                icon = Icons.Default.MoreVert,
                contentDescription = stringResource(R.string.more),
                items = listOf(
                    ConfigMenuItem(
                        text = stringResource(R.string.bubble_import_zip),
                        onClick = actions.onPickZip,
                    ),
                    ConfigMenuItem(
                        text = stringResource(R.string.import_on_line),
                        onClick = { showUrlDialog = true },
                    ),
                    ConfigMenuItem(
                        text = stringResource(R.string.help),
                        onClick = actions.onHelp,
                    ),
                ),
            )
        },
        multiSelectActions = {
            val selected = items.filter { it.dirName in state.multiSelect.selectedKeys }
            ConfigMultiSelectTextAction(stringResource(R.string.select_all)) {
                state.toggleSelectAllVisible(visibleKeys)
            }
            ConfigMultiSelectTextAction(stringResource(R.string.to_top)) {
                viewModel.toTopEntries(selected)
                state.exitMultiSelect()
            }
            ConfigMultiSelectTextAction(stringResource(R.string.export)) {
                viewModel.exportZip(selected)
                state.exitMultiSelect()
            }
            ConfigMultiSelectTextAction(stringResource(R.string.delete)) {
                pendingDelete = selected
            }
        },
        bottomBar = {
            ConfigAddBottomBar(
                text = stringResource(R.string.bubble_create_manual),
                onClick = viewModel::startCreate,
            )
        },
    ) { contentPadding ->
        BubbleList(
            items = items,
            state = state,
            activeDirName = activeDirName,
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            onApply = viewModel::applyEntry,
            onEdit = viewModel::startEdit,
            onDelete = { pendingDelete = listOf(it) },
            onToTop = { viewModel.toTopEntries(listOf(it)) },
            onExport = { viewModel.exportZip(listOf(it)) },
            onShare = viewModel::shareJson,
            onLongClick = { state.enterMultiSelect(it.dirName) },
            onToggleSelect = { state.toggleSelection(it.dirName) },
            header = {
                Column {
                    // 顶部说明文字
                    Text(
                        text = stringResource(R.string.bubble_manage_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = AppDimens.panelTopPadding),
                    )
                    // 强制软件气泡开关（已有字符串，直接使用）
                    BubbleToggleCard(
                        title = stringResource(R.string.bubble_force_software),
                        summary = stringResource(R.string.bubble_force_software_summary),
                        checked = forceSoftwareBubble,
                        onCheckedChange = {
                            forceSoftwareBubble = it
                            AppConfig.forceSoftwareParagraphBubble = it
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // dp 协议开关（默认开启）
                    BubbleToggleCard(
                        title = stringResource(R.string.bubble_dp_protocol),
                        summary = stringResource(R.string.bubble_dp_protocol_summary),
                        checked = dpProtocolEnabled,
                        onCheckedChange = {
                            dpProtocolEnabled = it
                            AppConfig.dpProtocolEnabled = it
                        },
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    BubbleToggleCard(
                        title = stringResource(R.string.native_review_card),
                        summary = stringResource(R.string.native_review_card_summary),
                        checked = nativeCardsEnabled,
                        onCheckedChange = viewModel::setNativeReviewCardEnabled,
                    )
                    Spacer(modifier = Modifier.height(AppDimens.panelTopPadding))
                    ConfigDialogRow(
                        title = stringResource(R.string.native_review_card_text_size),
                        value = stringResource(R.string.native_review_card_text_size_value, nativeCardTextSize),
                        modifier = Modifier
                            .heightIn(min = AppDimens.panelRowMinHeight),
                        onClick = { viewModel.setNativeReviewCardTextSizeDialogVisible(true) },
                    )
                    Spacer(modifier = Modifier.height(AppDimens.panelTopPadding))
                }
            },
        )
    }

    if (showNativeCardTextSizeDialog) {
        ConfigSliderDialog(
            title = stringResource(R.string.native_review_card_text_size),
            value = nativeCardTextSize,
            range = AppConfig.NATIVE_REVIEW_CARD_TEXT_SIZE_MIN..AppConfig.NATIVE_REVIEW_CARD_TEXT_SIZE_MAX,
            valueText = { nativeCardTextSizeFormat.format(it) },
            onConfirm = {
                viewModel.setNativeReviewCardTextSize(it)
                viewModel.setNativeReviewCardTextSizeDialogVisible(false)
            },
            onDismissRequest = { viewModel.setNativeReviewCardTextSizeDialogVisible(false) },
        )
    }

    draft?.let { config ->
        BubbleEditDialog(
            config = config,
            isEdit = viewModel.isEditingExisting,
            callbacks = BubbleEditCallbacks(
                onDraftChange = viewModel::updateDraft,
                onRequestColor = actions.onPickColor,
                onEditSvg = { actions.onEditSvg(config.svgTemplate) },
                onEditAudioBadgeSvg = { actions.onEditAudioBadgeSvg(config.audioBadgeSvgTemplate) },
                onEditNativeReviewTemplate = { actions.onEditNativeReviewTemplate(config.nativeReviewTemplate) },
                onSave = viewModel::saveDraft,
                onDismiss = viewModel::clearDraft,
            ),
        )
    }

    if (showUrlDialog) {
        ConfigUrlImportDialog(
            title = stringResource(R.string.import_on_line),
            history = urlHistory,
            onConfirm = { url ->
                showUrlDialog = false
                viewModel.importFromUrl(url)
            },
            onDismissRequest = { showUrlDialog = false },
        )
    }

    if (pendingDelete.isNotEmpty()) {
        AppConfirmDialog(
            title = stringResource(R.string.delete),
            text = stringResource(R.string.sure_del),
            confirmText = stringResource(R.string.ok),
            destructive = true,
            onConfirm = {
                viewModel.deleteEntries(pendingDelete)
                pendingDelete = emptyList()
                state.exitMultiSelect()
            },
            onDismissRequest = { pendingDelete = emptyList() },
        )
    }
}

@Composable
private fun BubbleList(
    items: List<BubblePackageManager.Entry>,
    state: ConfigManageState,
    activeDirName: String,
    modifier: Modifier = Modifier,
    onApply: (BubblePackageManager.Entry) -> Unit,
    onEdit: (BubblePackageManager.Entry) -> Unit,
    onDelete: (BubblePackageManager.Entry) -> Unit,
    onToTop: (BubblePackageManager.Entry) -> Unit,
    onExport: (BubblePackageManager.Entry) -> Unit,
    onShare: (BubblePackageManager.Entry) -> Unit,
    onLongClick: (BubblePackageManager.Entry) -> Unit,
    onToggleSelect: (BubblePackageManager.Entry) -> Unit,
    header: @Composable () -> Unit,
) {
    val listState = rememberLazyListState()
    Box(modifier = modifier) {
        // 设置与气泡共用滚动状态，避免短屏或大字号时设置挤占列表空间。
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = AppDimens.screenPadding,
                end = AppDimens.screenPadding,
                bottom = AppDimens.panelTopPadding + navigationBarBottomInset,
            ),
            verticalArrangement = Arrangement.spacedBy(AppDimens.panelTopPadding),
        ) {
            item(key = "bubble_settings") { header() }
            if (items.isEmpty()) {
                item(key = "bubble_empty") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            items(items, key = { "bubble_entry:${it.dirName}" }) { item ->
                BubbleCard(
                    entry = item,
                    isCurrent = item.dirName == activeDirName,
                    state = state,
                    onApply = { onApply(item) },
                    onEdit = { onEdit(item) },
                    onDelete = { onDelete(item) },
                    onToTop = { onToTop(item) },
                    onExport = { onExport(item) },
                    onShare = { onShare(item) },
                    onLongClick = { onLongClick(item) },
                    onToggleSelect = { onToggleSelect(item) },
                )
            }
        }
        VerticalScrollbar(
            state = listState,
            modifier = Modifier.align(Alignment.CenterEnd),
        )
    }
}

@Composable
private fun BubbleCard(
    entry: BubblePackageManager.Entry,
    isCurrent: Boolean,
    state: ConfigManageState,
    onApply: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onToTop: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onLongClick: () -> Unit,
    onToggleSelect: () -> Unit,
) {
    val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()) }
    val isBuiltin = entry.source == BubblePackageManager.Source.BUILTIN
    // 内置包已由卡片上的「内置」标签表达来源，摘要只保留日期，避免出现「内置 · 内置」
    val summary = if (isBuiltin || entry.config.updatedAt <= 0L) {
        ""
    } else {
        stringResource(R.string.bubble_source_local) + " · " + dateFormat.format(Date(entry.config.updatedAt))
    }
    ConfigManageCard(
        title = entry.config.name,
        summary = summary,
        isCurrent = isCurrent,
        showBuiltinBadge = isBuiltin,
        isMultiSelectMode = state.isMultiSelectMode,
        isSelected = entry.dirName in state.multiSelect.selectedKeys,
        leading = { BubblePreview(config = entry.config) },
        onLongClick = if (isBuiltin) null else onLongClick,
        onToggleSelect = onToggleSelect,
        actions = {
            ConfigActionButton(
                text = stringResource(R.string.apply),
                onClick = onApply,
                highlighted = isCurrent,
            )
            if (!isBuiltin) {
                ConfigActionButton(
                    text = stringResource(R.string.edit),
                    onClick = onEdit,
                )
            }
            ConfigItemMoreButton(
                items = buildList {
                    if (!isBuiltin) {
                        add(ConfigMenuItem(stringResource(R.string.to_top), onToTop))
                    }
                    add(ConfigMenuItem(stringResource(R.string.apply), onApply))
                    if (!isBuiltin) {
                        add(ConfigMenuItem(stringResource(R.string.edit), onEdit))
                        add(ConfigMenuItem(stringResource(R.string.export_str), onExport))
                        add(ConfigMenuItem(stringResource(R.string.share), onShare))
                    }
                    if (!isBuiltin && !isCurrent) {
                        add(ConfigMenuItem(stringResource(R.string.delete), onDelete))
                    }
                },
            )
        },
    )
}
@Composable
private fun BubbleToggleCard(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        }
    }
}