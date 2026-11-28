package com.script.rhino

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptPermissionPolicyTest {

    @Test
    fun policyIsEvaluatedForEveryCheck() {
        var allowed = true
        ScriptPermissionPolicy.isAllowed = { allowed }
        try {
            assertTrue(ScriptPermissionPolicy.check(ScriptPermission.COOKIE_READ))
            allowed = false
            assertFalse(ScriptPermissionPolicy.check(ScriptPermission.COOKIE_READ))
        } finally {
            ScriptPermissionPolicy.isAllowed = { true }
        }
    }

    @Test
    fun eachRequestedCapabilityHasIndependentPermission() {
        val denied = ScriptPermission.BOOK_DELETE
        ScriptPermissionPolicy.isAllowed = { it != denied }
        try {
            assertTrue(ScriptPermissionPolicy.check(ScriptPermission.BOOK_READ))
            assertTrue(ScriptPermissionPolicy.check(ScriptPermission.BOOK_MODIFY))
            assertFalse(ScriptPermissionPolicy.check(denied))
        } finally {
            ScriptPermissionPolicy.isAllowed = { true }
        }
    }
}
