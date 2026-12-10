package com.script.rhino

import org.junit.Assert.*
import org.junit.Test

/** 覆盖宿主身份快照；相同 URL 不能把脚本构造对象升级为可信源。 */
class ScriptSourceAccessTest {
    private class Source(var url: String) : ScriptSourceIdentity {
        override fun getKey() = url
        override fun equals(other: Any?) = other is Source && url == other.url
        override fun hashCode() = url.hashCode()
    }

    @Test fun nativeAndTrustedSourceKeepLegacyKeys() {
        val registry = SourceIdentityRegistry()
        val source = Source("https://a")
        assertEquals("https://a", registry.key(source, false))
        registry.bind(source, false)
        assertEquals("https://a", registry.key(source, true))
    }

    @Test fun constructedSameKeyAndNestedEnrollmentAreDenied() {
        val registry = SourceIdentityRegistry()
        registry.bind(Source("https://a"), false)
        val forged = Source("https://a")
        registry.bind(forged, true)
        assertThrows(SecurityException::class.java) { registry.key(forged, true) }
    }

    @Test fun mutableKeyCannotReadOrWriteAnotherSourcesStorage() {
        val registry = SourceIdentityRegistry()
        val source = Source("https://a")
        registry.bind(source, false)
        source.url = "https://victim"
        assertThrows(SecurityException::class.java) { registry.key(source, true) }
        source.url = "https://a"
        assertEquals("https://a", registry.key(source, true))
    }
}
