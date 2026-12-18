package io.legado.app.help.storage

import io.legado.app.constant.PreferKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCredentialPolicyTest {

    @Test
    fun deviceCredentialsAreExcludedWhileOrdinaryAndWebDavValuesRemainMigratable() {
        val source = mapOf<String, Any>(
            PreferKey.webServiceToken to "sentinel-web-token",
            PreferKey.backupPassword to "sentinel-backup-password",
            "ordinary_setting" to "keep-me",
            PreferKey.webDavPassword to "encrypted-webdav-sentinel",
        )

        val exported = BackupCredentialPolicy.filterMigratable(source)

        assertFalse(exported.containsKey(PreferKey.webServiceToken))
        assertFalse(exported.containsKey(PreferKey.backupPassword))
        assertEquals("keep-me", exported["ordinary_setting"])
        assertEquals("encrypted-webdav-sentinel", exported[PreferKey.webDavPassword])
    }

    @Test
    fun restoringLegacyValuesKeepsTargetDeviceCredentials() {
        val target = mutableMapOf<String, Any>(
            PreferKey.webServiceToken to "target-web-token",
            PreferKey.backupPassword to "target-backup-password",
            "ordinary_setting" to "old-value",
        )
        val legacy = mapOf<String, Any>(
            PreferKey.webServiceToken to "source-web-token",
            PreferKey.backupPassword to "source-backup-password",
            "ordinary_setting" to "restored-value",
        )

        target.putAll(BackupCredentialPolicy.filterMigratable(legacy))

        assertEquals("target-web-token", target[PreferKey.webServiceToken])
        assertEquals("target-backup-password", target[PreferKey.backupPassword])
        assertEquals("restored-value", target["ordinary_setting"])
        assertTrue(BackupCredentialPolicy.shouldMigrate(PreferKey.webDavPassword))
    }

    @Test
    fun restoringLegacyValuesDoesNotCreateSourceDeviceCredentialsOnNewTarget() {
        val target = mutableMapOf<String, Any>()
        val legacy = mapOf<String, Any>(
            PreferKey.webServiceToken to "source-web-token",
            PreferKey.backupPassword to "source-backup-password",
            "ordinary_setting" to true,
        )

        target.putAll(BackupCredentialPolicy.filterMigratable(legacy))

        assertEquals(mapOf<String, Any>("ordinary_setting" to true), target)
    }

    @Test
    fun filteringPreservesPreferenceTypesAndHighlightCompatibilityKeys() {
        val ordinary = mapOf<String, Any?>(
            "string" to "text",
            "int" to 42,
            "long" to 42L,
            "float" to 1.5f,
            "boolean" to true,
            "nullable" to null,
            PreferKey.highlightRuleItems to "legacy-highlight-sentinel",
            PreferKey.themeMode to "ordinary-theme-sentinel",
        )

        assertEquals(ordinary, BackupCredentialPolicy.filterMigratable(ordinary))
    }

    @Test
    fun filteringPreservesStringSetTypesIncludingEmptySets() {
        val source = mapOf<String, Any?>(
            "selected_tags" to setOf("fiction", "science"),
            "empty_tags" to emptySet<String>(),
        )

        val filtered = BackupCredentialPolicy.filterMigratable(source)

        assertEquals(setOf("fiction", "science"), filtered["selected_tags"])
        assertEquals(emptySet<String>(), filtered["empty_tags"])
        assertTrue(filtered["selected_tags"] is Set<*>)
        assertTrue(filtered["empty_tags"] is Set<*>)
    }

    @Test
    fun filteringAllowsExistingWebDavEncryptionRoundTrip() {
        val aes = BackupAES("sentinel-backup-key")
        val plainWebDavPassword = "sentinel-webdav-password"
        val source = mapOf(
            PreferKey.webDavPassword to aes.encryptBase64(plainWebDavPassword),
            PreferKey.backupPassword to "source-backup-password",
        )

        val exported = BackupCredentialPolicy.filterMigratable(source)
        val imported = BackupCredentialPolicy.filterMigratable(exported)
        val encrypted = imported.getValue(PreferKey.webDavPassword)

        assertNotEquals(plainWebDavPassword, encrypted)
        assertEquals(plainWebDavPassword, aes.decryptStr(encrypted))
        assertFalse(imported.containsKey(PreferKey.backupPassword))
    }
}
