package io.legado.app.ui.book.bookmark

import android.content.Context
import android.view.ViewGroup
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.Bookmark
import io.legado.app.databinding.ItemBookmarkBinding
import io.legado.app.utils.gone
import splitties.views.onClick
import splitties.views.onLongClick

/** 所有书签的分组列表。 */
class BookmarkAdapter(context: Context, val callback: Callback) :
    RecyclerAdapter<Bookmark, ItemBookmarkBinding>(context) {

    private val groups = BookmarkGroups()

    override fun getViewBinding(parent: ViewGroup): ItemBookmarkBinding {
        return ItemBookmarkBinding.inflate(inflater, parent, false)
    }

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemBookmarkBinding,
        item: Bookmark,
        payloads: MutableList<Any>
    ) {
        val collapsed = groups.isCollapsed(holder.bindingAdapterPosition)
        val density = binding.root.context.resources.displayMetrics.density
        val padding = if (collapsed) 0 else (8 * density).toInt()
        binding.root.setPadding(padding, padding, padding, padding)
        binding.tvChapterName.gone(collapsed)
        binding.tvBookText.gone(collapsed || item.bookText.isEmpty())
        binding.tvContent.gone(collapsed || item.content.isEmpty())
        // 回收的标题占位行不持有上一条书签的大段文本。
        binding.tvChapterName.text = if (collapsed) "" else item.chapterName
        binding.tvBookText.text = if (collapsed) "" else item.bookText
        binding.tvContent.text = if (collapsed) "" else item.content
    }

    override fun registerListener(holder: ItemViewHolder, binding: ItemBookmarkBinding) {
        binding.root.onClick {
            val position = holder.bindingAdapterPosition
            if (!groups.isCollapsed(position)) {
                getItem(position)?.let { callback.onItemClick(it, position) }
            }
        }
        binding.root.onLongClick {
            val position = holder.bindingAdapterPosition
            if (groups.isCollapsed(position)) false else {
                getItem(position)?.let { callback.onItemLongClick(it, position) } ?: false
            }
        }
    }

    fun getHeaderText(position: Int): String = groups.headerText(position)

    fun isItemHeader(position: Int): Boolean = groups.isHeader(position)

    fun isGroupCollapsed(position: Int): Boolean = groups.isCollapsed(position)

    fun toggleGroup(position: Int): Boolean = refreshIfChanged(groups.toggleGroup(position))

    fun collapseAll(): Boolean = refreshIfChanged(groups.collapseAll())

    fun expandAll(): Boolean = refreshIfChanged(groups.expandAll())

    fun isAllCollapsed(): Boolean = groups.isAllCollapsed()

    fun setItemsWithCollapse(items: List<Bookmark>) {
        groups.setItems(items)
        setItems(groups.visibleItems)
    }

    private fun refreshIfChanged(changed: Boolean): Boolean {
        if (changed) setItems(groups.visibleItems)
        return changed
    }

    interface Callback {
        fun onItemClick(bookmark: Bookmark, position: Int)
        fun onItemLongClick(bookmark: Bookmark, position: Int): Boolean
    }
}
