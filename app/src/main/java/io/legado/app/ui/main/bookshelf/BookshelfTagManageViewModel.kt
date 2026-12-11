package io.legado.app.ui.main.bookshelf

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.legado.app.constant.EventBus
import io.legado.app.domain.model.BookTagBook
import io.legado.app.domain.gateway.BookTagGateway
import io.legado.app.data.repository.BookTagRepositories
import io.legado.app.help.book.BookTagHelper
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.postEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书架标签管理 ViewModel。
 *
 * 使用裸 [viewModelScope.launch] 而非 [io.legado.app.help.coroutine.Coroutine]，
 * 因为本 ViewModel 不继承 [io.legado.app.base.BaseViewModel]，且变更操作需同步更新 UiState。
 */
class BookshelfTagManageViewModel(
    application: Application,
    private val repository: BookTagGateway,
) : AndroidViewModel(application) {

    constructor(application: Application) : this(application, BookTagRepositories.get(application))

    private var loadJob: kotlinx.coroutines.Job? = null

    private var focusGroupId: Long = -1L

    private val _uiState = MutableStateFlow(BookshelfTagManageUiState())
    val uiState: StateFlow<BookshelfTagManageUiState> = _uiState.asStateFlow()

    fun setFocusGroupId(groupId: Long) {
        focusGroupId = groupId
        loadTags()
    }

    /**
     * 加载所有分组及其标签数据。
     */
    fun loadTags() {
        _uiState.value = _uiState.value.copy(loading = true)
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.IO) {
                    val data = repository.managementView()
                    Triple(data.groups.map { group ->
                        BookshelfTagGroupUi(group.groupId, group.groupName, group.books,
                            group.tags.map { BookshelfTagItemUi(it.tag, it.assignedCount, it.visible) })
                    }, data.smartTags.tags.map {
                        SmartTagItemUi(it.id, it.name, it.description, it.assignedCount, it.enabled)
                    }, data.smartTags.enabled)
                }
                _uiState.value = _uiState.value.copy(
                    groups = data.first,
                    smartTags = data.second,
                    smartTagsEnabled = data.third,
                    focusGroupId = focusGroupId,
                    loading = false,
                )
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(loading = false)
                android.util.Log.e("AppTag.BookshelfTagManage", "加载标签失败", error)
                getApplication<Application>().toastOnUi(error.localizedMessage ?: "加载标签失败")
            }
        }
    }

    /**
     * 打开智能标签管理对话框。
     */
    fun showSmartTagDialog() {
        _uiState.value = _uiState.value.copy(dialog = BookshelfTagDialogState.SmartTags)
    }

    /**
     * 开关智能标签总开关。
     */
    fun setSmartTagsEnabled(enabled: Boolean) {
        mutate { repository.setSmartTagEnabled(null, enabled) }
    }

    /**
     * 开关某个智能标签（子标签）。
     */
    fun setSmartTagEnabled(ruleId: String, enabled: Boolean) {
        mutate { repository.setSmartTagEnabled(ruleId, enabled) }
    }

    /**
     * 打开添加标签对话框，让用户输入或选择标签。
     */
    fun showAddTagDialog(groupId: Long, groupName: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.AddTags(groupId, groupName),
        )
    }

    fun addTags(groupId: Long, tags: List<String>) {
        mutate { repository.createTags(groupId, tags) }
    }

    fun setTagVisible(groupId: Long, tag: String, visible: Boolean) {
        mutate { repository.setTagVisible(groupId, tag, visible) }
    }

    fun startManageBooks(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.ManageBooks(
                BookTagAssignmentUi(
                    groupId = group.groupId,
                    groupName = group.groupName,
                    tag = tag,
                    books = group.books,
                    initiallySelectedUrls = group.books.asSequence()
                        .filter { BookTagHelper.has(it.customTag, tag) }
                        .mapTo(linkedSetOf()) { it.bookUrl },
                ),
            ),
        )
    }

    fun confirmDeleteTag(group: BookshelfTagGroupUi, tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.DeleteConfirm(
                groupId = group.groupId,
                groupName = group.groupName,
                tag = tag,
                books = group.books,
            ),
        )
    }

    fun confirmRenameTag(tag: String) {
        _uiState.value = _uiState.value.copy(
            dialog = BookshelfTagDialogState.RenameTag(oldTag = tag),
        )
    }

    fun dismissDialog() {
        _uiState.value = _uiState.value.copy(dialog = null)
    }

    fun saveAssignment(assignment: BookTagAssignmentUi, selectedUrls: Set<String>) {
        dismissDialog()
        mutate { repository.assignSelection(assignment.tag, assignment.books.map { it.bookUrl }, selectedUrls) }
    }

    fun executeDeleteTag(groupId: Long, groupName: String, tag: String, books: List<BookTagBook>) {
        dismissDialog()
        mutate { repository.deleteTag(tag, groupId) }
    }

    /**
     * 执行标签重命名。
     *
     * 标签以文本形式存在每本书的 customTag 中，所以改名必须**全局**生效：覆盖所有带旧标签的
     * 书籍（不限当前分组）以及所有分组的标签配置（含隐藏列表）。只改当前分组会让其他分组
     * 留下同名的空标签，观感就像"改名时新建了一个标签、旧标签没删掉"。
     */
    fun executeRenameTag(oldTag: String, newTag: String) {
        dismissDialog()
        mutate { repository.renameTag(oldTag, newTag) }
    }

    /**
     * 保存标签排序结果到配置。
     */
    fun reorderTags(groupId: Long, newOrder: List<String>) {
        mutate { repository.reorderTags(groupId, newOrder) }
    }

    private fun mutate(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                postEvent(EventBus.BOOKSHELF_REFRESH, "")
                loadTags()
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (error: Exception) {
                android.util.Log.e("AppTag.BookshelfTagManage", "标签操作失败", error)
                getApplication<Application>().toastOnUi(error.localizedMessage ?: "标签操作失败")
            }
        }
    }
}
