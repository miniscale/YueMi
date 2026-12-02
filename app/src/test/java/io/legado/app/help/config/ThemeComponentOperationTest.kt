package io.legado.app.help.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeComponentOperationTest {
    @Test fun `缺失或未选组件保持当前`() {
        assertEquals(ThemeComponentOperation.Keep, ThemeComponentOperation.select(null, true))
        assertEquals(ThemeComponentOperation.Keep, ThemeComponentOperation.select("style", false))
    }

    @Test fun `只有选中且存在的组件才设置`() {
        assertEquals(ThemeComponentOperation.Set("style"), ThemeComponentOperation.select("style", true))
        assertTrue(ThemeComponentOperation.Reset != ThemeComponentOperation.Keep)
    }

}
