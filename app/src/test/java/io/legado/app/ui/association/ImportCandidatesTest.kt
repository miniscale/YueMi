package io.legado.app.ui.association

import org.junit.Test

/** 独立 JVM 入口与常规单测共用断言，不依赖 Android。 */
class ImportCandidatesTest {
    @Test
    fun sourceDefaultsPreserveDuplicatesAndOrder() {
        val candidates = sourceCandidates()
        check(candidates.items.map { it.incoming } == listOf(10, 20, 30, 20, 15))
        check(candidates.items.map { it.selected } == listOf(true, false, true, false, false))
        check(candidates.items.map { it.isNew } == listOf(true, false, false, false, false))
        check(candidates.items.map { it.isUpdate } == listOf(false, false, true, false, false))
        check(candidates.selectCount == 2 && !candidates.isSelectAll)
    }

    @Test
    fun subsetTogglesLeaveOtherCandidatesUntouched() {
        val candidates = sourceCandidates()
        candidates.toggleSelection { it.isNew }
        check(candidates.selectCount == 1)
        candidates.toggleSelection { it.isUpdate }
        check(candidates.selectCount == 0)
        candidates.setSelected(3, true)
        check(candidates.items[3].selected && !candidates.items[1].selected)
        candidates.toggleSelection { it.isNew }
        check(candidates.items.map { it.selected } == listOf(true, false, false, true, false))
        candidates.toggleSelection()
        check(candidates.isSelectAll && candidates.selectCount == 5)
        candidates.toggleSelection()
        check(candidates.selectCount == 0)
        candidates.setSelected(1, true)
        check(candidates.items.filter { it.selected }.map { it.incoming } == listOf(20))
    }

    @Test
    fun editingKeepsComparisonSnapshotAndSelection() {
        val candidates = sourceCandidates()
        val edited = candidates.items[1]
        candidates.setSelected(1, true)
        edited.incoming = 99
        check(edited.existing == 20 && edited.selected && !edited.isUpdate)
        check(candidates.items[1] === edited)
        candidates.setSelected(-1, true)
        candidates.setSelected(99, true)
        check(candidates.selectCount == 3)
    }

    @Test
    fun emptyListAndEmptySubsetAreAllSelected() {
        val candidates = ImportCandidates<Int, Int>()
        check(candidates.isSelectAll && candidates.selectCount == 0)
        candidates.toggleSelection()
        check(candidates.isSelectAll)
        candidates.addAll(listOf(1, 2))
        candidates.compare({ if (it == 1) null else 0 })
        check(candidates.isAllSelected { it.isUpdate })
        val original = candidates.items.map { it.selected }
        candidates.toggleSelection { it.isUpdate }
        check(candidates.items.map { it.selected } == original)
    }

    @Test
    fun parsingDoesNotExposeSelectablePendingCandidates() {
        val candidates = ImportCandidates<Int, Int>()
        candidates.addAll(listOf(1, 2))
        candidates.toggleSelection()
        candidates.toggleSelection { it.isNew }
        candidates.setSelected(0, true)
        check(candidates.isSelectAll && candidates.selectCount == 0)
        check(candidates.items.none { it.selected })
        candidates.compare({ null })
        check(candidates.selectCount == 2)
    }

    @Test
    fun replaceRulesSelectOnlyNewEvenWhenContentDiffers() {
        val rules = ImportCandidates<Int, Int>()
        rules.addAll(listOf(1, 2, 2))
        rules.compare({ if (it == 1) null else 0 })
        check(rules.items.map { it.selected } == listOf(true, false, false))
        check(rules.items.none { it.isUpdate })
    }

    private fun sourceCandidates() = ImportCandidates<Int, Int>().apply {
        addAll(listOf(10, 20, 30, 20, 15))
        compare({ if (it == 10) null else 20 }) { incoming, existing -> incoming > existing }
    }

    companion object {
        @JvmStatic
        fun main(args: Array<String>) {
            ImportCandidatesTest().apply {
                sourceDefaultsPreserveDuplicatesAndOrder()
                subsetTogglesLeaveOtherCandidatesUntouched()
                editingKeepsComparisonSnapshotAndSelection()
                emptyListAndEmptySubsetAreAllSelected()
                replaceRulesSelectOnlyNewEvenWhenContentDiffers()
                parsingDoesNotExposeSelectablePendingCandidates()
            }
            println("PASS: 6 candidate regression cases")
        }
    }
}
