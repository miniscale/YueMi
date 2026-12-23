package io.legado.app.ui.main.explore.compose

import io.legado.app.data.entities.rule.ExploreKind
import io.legado.app.data.entities.rule.FlexChildStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class ExploreKindDisplayTest {
    @Test
    fun `动态名称同时用于胶囊展示和测宽文案`() {
        val display = resolveExploreKindDisplay(ExploreKind(title = "短"), "动态长名称", null)
        assertEquals("动态长名称", display.name)
        assertEquals("动态长名称", display.chipText)
    }

    @Test
    fun `选择项使用当前长选项而不是默认短选项`() {
        val kind = ExploreKind(title = "平台", type = ExploreKind.Type.select,
            chars = listOf("短", "切换后的长选项"), default = "短")
        assertEquals("切换后的长选项", resolveExploreKindDisplay(kind, "动态平台名称", "切换后的长选项").value)
        assertEquals("短", resolveExploreKindDisplay(kind, "平台", "越界").value)
        assertEquals("短", resolveExploreKindDisplay(kind, "平台", null).value)
    }

    @Test
    fun `开关保留已存标记并按对齐规则拼接动态名称`() {
        val kind = ExploreKind(title = "开关", type = ExploreKind.Type.toggle,
            chars = listOf("关", "开"), style = FlexChildStyle(layout_justifySelf = "right"))
        val display = resolveExploreKindDisplay(kind, "动态名称", "自定义标记")
        assertEquals("动态名称自定义标记", display.chipText)
        assertEquals("自定义标记", display.value)
    }

    @Test
    fun `选择项越界只影响显示不改写原保存值`() {
        val kind = ExploreKind(title = "模式", type = ExploreKind.Type.select, chars = listOf("首项"), default = "越界默认")
        assertEquals("首项", resolveExploreKindDisplay(kind, "模式", "旧模式").value)
        assertEquals("首项", resolveExploreKindDisplay(kind, "模式", null).value)
    }
}
