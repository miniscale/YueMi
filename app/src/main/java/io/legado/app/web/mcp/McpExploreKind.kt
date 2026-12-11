package io.legado.app.web.mcp

import io.legado.app.data.entities.rule.ExploreKind

/**
 * 仅描述 MCP 可见的分类角色，不执行本地发现页的 action、输入控件或 WebView。
 * 类型分支对齐本地 ExploreKindItem；HTML 在本地只渲染，因此对远端作为被动内容暴露。
 * 保留既有角色字符串，错误分类即使在 url 中携带错误详情也不得当作抓取目标。
 */
internal fun ExploreKind.mcpRenderRole(): String = when (type) {
    ExploreKind.Type.url -> when {
        title.startsWith("ERROR:") -> "error"
        !url.isNullOrBlank() -> "category"
        else -> "passive"
    }
    ExploreKind.Type.button -> if (action.isNullOrBlank()) "passive" else "button"
    ExploreKind.Type.text -> "text_input"
    ExploreKind.Type.toggle -> "toggle"
    ExploreKind.Type.select -> "select"
    ExploreKind.Type.html -> "passive"
    else -> "unsupported"
}

/** 只有普通 URL 分类可直接请求书单，交互控件仍由 App 页面处理。 */
internal fun ExploreKind.isMcpOpenableCategory(): Boolean = mcpRenderRole() == "category"
