package io.legado.app.lib.permission

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RequestRoutingContractTest {
    @Test fun `setting result protocol remains compatible`() {
        assertEquals(2, Request.TYPE_REQUEST_SETTING)
        assertFalse(Request::class.java.declaredMethods.any { it.name == "toSetting" })
    }
}
