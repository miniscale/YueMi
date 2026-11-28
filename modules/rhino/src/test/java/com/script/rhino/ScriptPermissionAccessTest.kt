package com.script.rhino

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ScriptPermissionAccessTest {
    @After
    fun reset() { ScriptPermissionPolicy.isAllowed = { true } }

    @Test
    fun cookieCapabilitiesAreIndependentAndCheckedAtCallTime() {
        val type = "io.legado.app.help.http.CookieStore"
        ScriptPermissionAccess.checkMember(type, "getCookie")
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.COOKIE_READ }
        assertThrows(SecurityException::class.java) {
            ScriptPermissionAccess.checkMember(type, "getCookie")
        }
        ScriptPermissionAccess.checkMember(type, "setCookie", arrayOf("url", "a=b"))
    }

    @Test
    fun emptyCookieWriteAlsoRequiresDelete() {
        ScriptPermissionPolicy.isAllowed = { it != ScriptPermission.COOKIE_DELETE }
        assertThrows(SecurityException::class.java) {
            ScriptPermissionAccess.checkMember(
                "io.legado.app.help.http.CookieStore", "setCookie", arrayOf("url", "")
            )
        }
    }

    @Test
    fun bookReadModifyDeleteAndVariableBridgeAreSeparated() {
        ScriptPermissionPolicy.isAllowed = { it == ScriptPermission.BOOK_READ }
        ScriptPermissionAccess.checkMember("io.legado.app.data.entities.Book", "getName")
        for (name in listOf("setName", "save", "delete", "putVariable")) {
            assertThrows(SecurityException::class.java) {
                ScriptPermissionAccess.checkMember("io.legado.app.data.entities.Book", name)
            }
        }
        assertThrows(SecurityException::class.java) {
            ScriptPermissionAccess.checkMember("io.legado.app.model.analyzeRule.AnalyzeRule", "put")
        }
    }

    @Test
    fun packageMatchingUsesBoundariesAndCoversNestedClasses() {
        assertEquals(ScriptPermission.JAVA_NET, ScriptPermissionAccess.classPermission("java.net.URI"))
        assertEquals(ScriptPermission.ANDROID_OS, ScriptPermissionAccess.classPermission("android.os.Build\$VERSION"))
        assertEquals(null, ScriptPermissionAccess.classPermission("java.network.Other"))
        ScriptPermissionPolicy.isAllowed = { false }
        assertThrows(SecurityException::class.java) {
            ScriptPermissionAccess.checkClass("java.net.URI")
        }
    }
}
