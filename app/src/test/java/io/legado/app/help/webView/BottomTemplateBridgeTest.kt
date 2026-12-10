package io.legado.app.help.webView

import org.junit.Assert.*
import org.junit.Test

class BottomTemplateBridgeTest {
    @Test fun remoteAndChildFramesNeverGainTemplateAuthority() {
        val policy = BottomTemplateBridgePolicy(false)
        assertFalse(policy.allows(BottomTemplateBridgePolicy.PAGE, BottomTemplateBridgePolicy.ORIGIN, true))
        val template = BottomTemplateBridgePolicy(true)
        assertFalse(template.allows(BottomTemplateBridgePolicy.PAGE, BottomTemplateBridgePolicy.ORIGIN, false))
        assertFalse(template.allows(BottomTemplateBridgePolicy.PAGE, "https://evil.example", true))
        assertTrue(template.allows(BottomTemplateBridgePolicy.PAGE, BottomTemplateBridgePolicy.ORIGIN, true))
    }

    @Test fun navigationRevokesEvenWhenHistoryReturnsToTemplate() {
        val template = BottomTemplateBridgePolicy(true)
        template.navigation("https://evil.example/")
        template.navigation(BottomTemplateBridgePolicy.PAGE)
        assertFalse(template.allows(BottomTemplateBridgePolicy.PAGE, BottomTemplateBridgePolicy.ORIGIN, true))
    }
}
