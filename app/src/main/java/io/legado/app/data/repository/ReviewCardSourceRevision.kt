package io.legado.app.data.repository

/** 书源缺失时仍生成稳定摘要；与先前存在时的摘要区分，以便识别书源删除。 */
object ReviewCardSourceRevision {
    fun fingerprint(sourceKey: String, readSource: (String) -> String?): String {
        val current = readSource(sourceKey)
        return ReviewCardAuthFingerprint.hash(sourceKey, if (current == null) "missing" else "present", current.orEmpty())
    }
}
