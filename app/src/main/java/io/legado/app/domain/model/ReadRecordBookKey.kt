package io.legado.app.domain.model

/** 精确书籍身份，避免书名或作者包含分隔符时发生缓存键碰撞。 */
data class ReadRecordBookKey(val name: String, val author: String)
