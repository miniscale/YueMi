package io.legado.app.ui.widget

import android.text.StaticLayout
import android.view.LayoutInflater
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.databinding.ItemLogBinding

/** 新输入从第一项开始。追加日志时保持定位，原位置不存在才选最后一项。 */
internal class LogFindState {
    private var matches = emptyList<FindOccurrence>()
    var index = -1
        private set
    val count get() = matches.size
    val current get() = matches.getOrNull(index)

    fun search(logs: List<String>, query: String, refresh: Boolean = false) {
        val previous = current
        matches = buildList {
            if (query.isBlank()) return@buildList
            logs.forEachIndexed { item, text ->
                var start = text.indexOf(query, ignoreCase = true)
                while (start >= 0) {
                    add(FindOccurrence(item, start))
                    start = text.indexOf(query, start + query.length, ignoreCase = true)
                }
            }
        }
        index = previous?.let { matches.indexOf(it) }?.takeIf { it >= 0 }
            ?: if (refresh || matches.isEmpty()) matches.lastIndex else 0
    }

    fun move(step: Int) {
        if (count > 0) index = Math.floorMod(index + step, count)
    }
}

/** 书源、订阅调试页共享定位逻辑。宿主页负责开关查找栏和返回键生命周期。 */
internal class LogFindController(
    private val bar: LogFindBar,
    private val list: RecyclerView,
    private val logs: () -> List<String>,
    private val highlight: (String?, FindOccurrence?) -> Unit,
    private val select: (FindOccurrence?) -> Unit,
) {
    private val state = LogFindState()
    private val paint by lazy {
        ItemLogBinding.inflate(LayoutInflater.from(list.context), list, false).textView.paint
    }

    init {
        bar.onSearch = { query ->
            state.search(logs(), query)
            highlight(query.takeUnless { it.isBlank() }, state.current)
            if (query.isBlank()) bar.clearCount() else showPosition()
        }
        bar.onNext = { move(1) }
        bar.onPrev = { move(-1) }
    }

    /** 被动刷新只更新高亮和计数，避免打断手动滚动。 */
    fun refresh() {
        if (!bar.isVisible || bar.query.isBlank()) return
        val previous = state.current
        state.search(logs(), bar.query, refresh = true)
        if (previous != state.current) select(state.current)
        bar.setCount(state.index + 1, state.count)
    }

    private fun move(step: Int) {
        if (state.count == 0) return
        state.move(step)
        select(state.current)
        showPosition()
    }

    private fun showPosition() {
        bar.setCount(state.index + 1, state.count)
        val occurrence = state.current ?: return
        val manager = list.layoutManager as? LinearLayoutManager ?: return
        val text = logs().getOrNull(occurrence.item) ?: return
        val width = list.width - list.paddingLeft - list.paddingRight
        if (width <= 0) return
        // 长日志可能跨屏，按实际画笔定位到条目中的匹配行。
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).build()
        val y = layout.getLineTop(layout.getLineForOffset(occurrence.start))
        manager.scrollToPositionWithOffset(occurrence.item, list.height / 4 - y)
    }
}
