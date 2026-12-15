package io.legado.app.domain.model

/** 选择时冻结操作范围，日期和片段不会在确认时退化为整书。 */
sealed interface RecordSelection {
    data class Book(val device: String, val name: String, val author: String) : RecordSelection
    data class Day(val device: String, val name: String, val author: String, val date: String) : RecordSelection
    data class Sessions(val ids: List<Long>) : RecordSelection
}
