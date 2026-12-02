package io.legado.app.data.repository

/** Stable absence distinguishes a new unsaved source from deletion of a previously captured row. */
object ReviewCardSourceRevision {
    fun fingerprint(sourceKey: String, readSource: (String) -> String?): String {
        val current = readSource(sourceKey)
        return ReviewCardAuthFingerprint.hash(sourceKey, if (current == null) "missing" else "present", current.orEmpty())
    }
}
