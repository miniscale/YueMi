package io.legado.app.lib.cronet

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CronetFallbackPolicyTest {
    @Test
    fun writesAndUnknownBodiesAreNotReplayed() {
        listOf("POST", "PUT", "DELETE", "PATCH").forEach {
            assertFalse(CronetFallbackPolicy.canReplay(it, false, false))
        }
        assertFalse(CronetFallbackPolicy.canReplay("GET", true, false))
        assertFalse(CronetFallbackPolicy.canReplay("GET", false, true))
    }

    @Test
    fun safeBodylessReadsCanFallback() {
        listOf("GET", "HEAD", "OPTIONS").forEach {
            assertTrue(CronetFallbackPolicy.canReplay(it, false, false))
        }
    }
}
