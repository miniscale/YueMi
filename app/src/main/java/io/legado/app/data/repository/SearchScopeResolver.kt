package io.legado.app.data.repository

import io.legado.app.data.appDb
import io.legado.app.data.dao.BookSourceDao
import io.legado.app.data.entities.BookSourcePart
import io.legado.app.utils.splitNotBlank

internal data class ResolvedScope(val scope: String, val parts: List<BookSourcePart>)

/** 只解析本次范围。显式点选允许停用源，整组失效仍回退到全部启用源。 */
internal fun resolveSearchScope(raw: String, dao: BookSourceDao = appDb.bookSourceDao): ResolvedScope {
    val parts = linkedSetOf<BookSourcePart>()
    var scope = raw
    if (raw.contains("::")) {
        raw.split(";;").map { it.substringAfter("::") }.distinct().chunked(900).forEach { urls ->
            val byUrl = dao.selectedParts(urls).associateBy { it.bookSourceUrl }
            urls.mapNotNullTo(parts) { byUrl[it] }
        }
    } else if (raw.isNotEmpty()) {
        val groups = raw.splitNotBlank(",")
        val valid = groups.distinct().filter { group ->
            val sources = dao.getEnabledPartByGroup(group)
            parts.addAll(sources)
            sources.isNotEmpty()
        }.toSet()
        if (groups.any { it !in valid }) scope = groups.filter { it in valid }.joinToString(",")
    }
    if (parts.isEmpty()) return ResolvedScope("", dao.allEnabledPart)
    return ResolvedScope(scope, parts.sortedBy { it.customOrder })
}
