package io.legado.app.ui.association

/** 将候选与比较时的本地快照、分类和选择绑定，编辑内容不重置用户选择或原分类。 */
data class ComparedImportCandidate<I, E>(
    var incoming: I,
    val existing: E? = null,
    var selected: Boolean = false,
    val isUpdate: Boolean = false
) {
    val isNew: Boolean get() = existing == null
}

/**
 * 三类导入器共用的有序候选状态，不去重；持久化和字段保留策略仍由各 ViewModel 负责。
 * 比较结束后再交给界面，避免界面分别维护数据与选择列表。
 */
class ImportCandidates<I, E> {
    private val candidates = arrayListOf<ComparedImportCandidate<I, E>>()
    private var comparisonComplete = false
    val items: List<ComparedImportCandidate<I, E>> get() = candidates
    val isSelectAll: Boolean get() = isAllSelected()
    val selectCount: Int get() = if (comparisonComplete) candidates.count { it.selected } else 0

    /** 解析期间先收集内容，尚未比较时不能被界面勾选。 */
    fun add(incoming: I) {
        comparisonComplete = false
        candidates.add(ComparedImportCandidate(incoming))
    }

    /** 按输入顺序收集，重复来源也保留为独立候选。 */
    fun addAll(incoming: Iterable<I>) {
        incoming.forEach(::add)
    }

    /** 只在解析完成后比较；默认仅选新增，时间更新策略由书源/RSS 显式提供。 */
    fun compare(findExisting: (I) -> E?, isUpdated: (I, E) -> Boolean = { _, _ -> false }) {
        comparisonComplete = false
        candidates.indices.forEach { index ->
            val incoming = candidates[index].incoming
            val existing = findExisting(incoming)
            val updated = existing != null && isUpdated(incoming, existing)
            candidates[index] = ComparedImportCandidate(incoming, existing, existing == null || updated, updated)
        }
        comparisonComplete = true
    }

    /** 空集合（含空分类）沿用旧界面的全选语义。 */
    fun isAllSelected(predicate: (ComparedImportCandidate<I, E>) -> Boolean = { true }): Boolean =
        !comparisonComplete || candidates.all { !predicate(it) || it.selected }

    /** 对指定分类整体切换，其余候选保持原选择。 */
    fun toggleSelection(predicate: (ComparedImportCandidate<I, E>) -> Boolean = { true }) {
        if (!comparisonComplete) return
        val selected = !isAllSelected(predicate)
        candidates.forEach { if (predicate(it)) it.selected = selected }
    }

    /** RecyclerView 移除/重绑期间可能给出无效位置，忽略该次选择。 */
    fun setSelected(position: Int, selected: Boolean) {
        if (!comparisonComplete) return
        candidates.getOrNull(position)?.selected = selected
    }
}
