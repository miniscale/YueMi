package io.legado.app.ui.main.explore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import io.legado.app.data.entities.rule.ExploreKind

/** 估宽与实际控件共用的展示快照，避免为测宽再执行一次 viewName 脚本。 */
@Immutable
internal data class ExploreKindDisplay(
    val name: String,
    val value: String,
    val chipText: String,
)

/** 仅选择项对越界值做显示回退；开关仍保留脚本写入的自定义标记。 */
internal fun resolveExploreKindDisplay(
    kind: ExploreKind,
    name: String,
    savedValue: String?,
): ExploreKindDisplay {
    val chars = kind.charsOrDefault()
    val current = savedValue.takeUnless { it.isNullOrEmpty() } ?: (kind.default ?: chars[0])
    val value = if (kind.type == ExploreKind.Type.select) {
        current.takeIf { it in chars } ?: chars[0]
    } else {
        current
    }
    val chipText = if (kind.type == ExploreKind.Type.toggle) {
        if (kind.style().layout_justifySelf == "right") name + value else value + name
    } else {
        name
    }
    return ExploreKindDisplay(name, value, chipText)
}

@Composable
internal fun rememberExploreKindDisplay(
    sourceUrl: String,
    kind: ExploreKind,
    controller: ExploreKindsController,
): ExploreKindDisplay {
    val name by rememberKindName(sourceUrl, kind, controller)
    val isChoice = kind.type == ExploreKind.Type.select || kind.type == ExploreKind.Type.toggle
    if (!isChoice) return ExploreKindDisplay(name, "", name)
    val chars = remember(kind.chars) { kind.charsOrDefault() }
    val infoMap = remember(sourceUrl, controller) { controller.infoMap(sourceUrl) }
    val version = controller.infoMapVersion(sourceUrl)
    val display = remember(kind, name, infoMap, version) {
        resolveExploreKindDisplay(kind, name, infoMap[kind.title])
    }
    // 只补缺失默认值；越界的旧值仍保留给规则读取，与表单调用方的既有语义一致。
    LaunchedEffect(sourceUrl, controller, kind.title, kind.default, chars) {
        if (infoMap[kind.title].isNullOrEmpty()) {
            infoMap[kind.title] = kind.default ?: chars[0]
        }
    }
    return display
}
