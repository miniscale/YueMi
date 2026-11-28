package io.legado.app.help

import com.script.rhino.ScriptPermission
import com.script.rhino.ScriptPermissionPolicy
import io.legado.app.data.entities.BaseSource
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class JsToastPermissionTest {
    private val previousPolicy = ScriptPermissionPolicy.isAllowed

    @After
    fun tearDown() {
        ScriptPermissionPolicy.isAllowed = previousPolicy
    }

    @Test
    fun disabledToastsReturnBeforeLoadingPlatformOrSourceState() {
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.TOAST }
        val java = object : JsExtensions {
            override fun getSource(): BaseSource? = error("Disabled toast must not inspect source")
            override fun getTag(): String? = error("Disabled toast must not inspect source")
        }
        java.toast("hidden")
        java.longToast("hidden")
    }

    @Test
    fun disabledLongDurationUsesTheShortToastPath() {
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.LONG_TOAST }
        val messages = mutableListOf<Any?>()
        val java = object : JsExtensions {
            override fun getSource(): BaseSource? = null
            override fun getTag(): String? = null
            override fun toast(msg: Any?) { messages += msg }
        }
        java.longToast("short")
        assertEquals(listOf("short"), messages)
    }
}
