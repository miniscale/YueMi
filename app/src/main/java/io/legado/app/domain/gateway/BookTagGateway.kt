package io.legado.app.domain.gateway

import io.legado.app.domain.model.BookTagGroupView
import io.legado.app.domain.model.BookTagStats
import io.legado.app.domain.model.BookTagDetail
import io.legado.app.domain.model.BookTagsView
import io.legado.app.domain.model.BookTagUpdateResult
import io.legado.app.domain.model.TagAssignResult
import io.legado.app.domain.model.TagRenameResult
import io.legado.app.domain.model.TagDeleteResult
import io.legado.app.domain.model.SmartTagState
import io.legado.app.domain.model.BookTagManagementView

/** 标签管理和远程工具共用的读写契约。 */
interface BookTagGateway {
    suspend fun listGroupTags(
        groupIds: List<Long> = emptyList(),
        includeSmart: Boolean = false,
        includeHidden: Boolean = true,
    ): List<BookTagGroupView>
    suspend fun tagStats(): BookTagStats
    suspend fun tagDetail(tag: String, groupId: Long = -1L): BookTagDetail
    suspend fun bookTags(bookUrl: String, includeSmart: Boolean = true): BookTagsView
    suspend fun updateBookTags(
        bookUrl: String,
        mode: String,
        tags: List<String> = emptyList(),
    ): BookTagUpdateResult
    suspend fun assignTag(
        tag: String,
        bookUrls: Collection<String>,
        selected: Boolean,
    ): TagAssignResult
    suspend fun assignSelection(
        tag: String,
        bookUrls: Collection<String>,
        selectedUrls: Set<String>,
    ): TagAssignResult
    suspend fun createTags(groupId: Long, tags: List<String>): List<String>
    suspend fun renameTag(oldTag: String, newTag: String): TagRenameResult
    suspend fun deleteTag(tag: String, groupId: Long = -1L): TagDeleteResult
    suspend fun setTagVisible(groupId: Long, tag: String, visible: Boolean): Unit
    suspend fun reorderTags(groupId: Long, ordered: List<String>): List<String>
    suspend fun smartTagState(): SmartTagState
    suspend fun setSmartTagEnabled(ruleId: String?, enabled: Boolean): Unit
    suspend fun managementView(): BookTagManagementView
}
