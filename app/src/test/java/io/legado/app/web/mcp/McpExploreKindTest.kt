package io.legado.app.web.mcp

import io.legado.app.data.entities.rule.ExploreKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpExploreKindTest {
    @Test
    fun onlyNonErrorUrlKindsWithTargetsCanFetchBooks() {
        assertTrue(ExploreKind(title = "分类", url = "https://example.test/list").isMcpOpenableCategory())
        assertFalse(ExploreKind(title = "ERROR:解析失败", url = "stack trace").isMcpOpenableCategory())
        assertFalse(ExploreKind(title = "占位", url = " ").isMcpOpenableCategory())
        for (type in listOf("button", "text", "toggle", "select", "html", "unknown")) {
            assertFalse(type, ExploreKind(type = type, url = "https://example.test/list", action = "run()").isMcpOpenableCategory())
        }
    }

    @Test
    fun wireRolesFollowLocalComposeTypesWithoutRunningActions() {
        val cases = listOf(
            ExploreKind(url = "url") to "category",
            ExploreKind(title = "ERROR:bad", url = "details") to "error",
            ExploreKind() to "passive",
            ExploreKind(type = "button", action = "run()") to "button",
            ExploreKind(type = "button", action = " ") to "passive",
            ExploreKind(type = "text") to "text_input",
            ExploreKind(type = "toggle") to "toggle",
            ExploreKind(type = "select") to "select",
            ExploreKind(type = "html", title = "<useweb>content") to "passive",
            ExploreKind(type = "unknown", url = "url") to "unsupported"
        )
        cases.forEach { (kind, role) -> assertEquals(kind.toString(), role, kind.mcpRenderRole()) }
    }
}
