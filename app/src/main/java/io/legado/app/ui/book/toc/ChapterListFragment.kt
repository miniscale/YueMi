package io.legado.app.ui.book.toc

import android.annotation.SuppressLint
import android.app.Activity.RESULT_OK
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.drawable.InsetDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.VMBaseFragment
import io.legado.app.constant.AppLog
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookChapter
import io.legado.app.databinding.FragmentChapterListBinding
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ChapterSearch
import io.legado.app.help.book.ChapterSearch.Filter
import io.legado.app.help.book.isLocal
import io.legado.app.help.book.isVideo
import io.legado.app.help.book.readSimulating
import io.legado.app.help.book.simulatedTotalChapterNum
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.Selector
import io.legado.app.lib.theme.accentColor
import io.legado.app.lib.theme.bottomBackground
import io.legado.app.lib.theme.getPrimaryTextColor
import io.legado.app.ui.widget.recycler.UpLinearLayoutManager
import io.legado.app.ui.widget.recycler.VerticalDivider
import io.legado.app.utils.ColorUtils
import io.legado.app.utils.applyNavigationBarPadding
import io.legado.app.utils.dpToPx
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.gone
import io.legado.app.utils.observeEvent
import io.legado.app.utils.observeEventSticky
import io.legado.app.utils.viewbindingdelegate.viewBinding
import io.legado.app.utils.visible
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers.Default
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.Dispatchers.Main
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ChapterListFragment : VMBaseFragment<TocViewModel>(R.layout.fragment_chapter_list),
    ChapterListAdapter.Callback,
    TocViewModel.ChapterListCallBack {
    override val viewModel by activityViewModels<TocViewModel>()
    private val binding by viewBinding(FragmentChapterListBinding::bind)
    private val mLayoutManager by lazy { UpLinearLayoutManager(requireContext()) }
    private val adapter by lazy { ChapterListAdapter(requireContext(), this) }
    private var durChapterIndex = 0
    private var shouldAutoScrollToCurrent = false
    private val viewScope get() = viewLifecycleOwner.lifecycleScope
    private var catalog: ChapterSearch.Catalog? = null
    private val chapterList get() = catalog?.chapters
    private var query = ""
    private var loadJob: Job? = null
    private var searchJob: Job? = null

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) = binding.run {
        viewModel.chapterListCallBack = this@ChapterListFragment
        val bbg = bottomBackground
        val btc = requireContext().getPrimaryTextColor(ColorUtils.isColorLight(bbg))
        llChapterBaseInfo.setBackgroundColor(bbg)
        tvCurrentChapterInfo.setTextColor(btc)
        ivChapterTop.setColorFilter(btc, PorterDuff.Mode.SRC_IN)
        ivChapterBottom.setColorFilter(btc, PorterDuff.Mode.SRC_IN)
        initRecyclerView()
        initView()
        viewModel.bookData.observe(viewLifecycleOwner) {
            initBook(it)
        }
    }

    override fun onDestroyView() {
        if (viewModel.chapterListCallBack === this) viewModel.chapterListCallBack = null
        super.onDestroyView()
    }

    private fun initRecyclerView() {
        binding.recyclerView.layoutManager = mLayoutManager
        binding.recyclerView.scrollBarSize =
            ViewConfiguration.get(requireContext()).scaledScrollBarSize
        binding.recyclerView.setHideScrollbar(false)
        binding.recyclerView.addItemDecoration(VerticalDivider(requireContext()))
        // 完全禁用 itemAnimator:
        // 1. 折叠/展开卷时 AsyncListDiffer 触发大量 insert/remove 动画, 导致整个列表跳动
        // 2. upDisplayTitles 逐项 notifyItemChanged 触发 change 动画, 导致闪烁
        // 目录列表不需要任何 item 动画, 折叠/展开和内容更新都应即时完成
        binding.recyclerView.itemAnimator = null
        binding.recyclerView.adapter = adapter
    }

    private fun initView() = binding.run {
        ivChapterTop.setOnClickListener {
            mLayoutManager.scrollToPositionWithOffset(0, 0)
        }
        ivChapterBottom.setOnClickListener {
            if (adapter.itemCount > 0) {
                mLayoutManager.scrollToPositionWithOffset(adapter.itemCount - 1, 0)
            }
        }
        tvCurrentChapterInfo.setOnClickListener {
            val position = adapter.getItems().indexOfFirst { it.index == durChapterIndex }
            if (position >= 0) mLayoutManager.scrollToPositionWithOffset(position, 0)
        }
        binding.llChapterBaseInfo.applyNavigationBarPadding()
    }

    @SuppressLint("SetTextI18n")
    private fun initBook(book: Book) {
        AppLog.putReaderDebug("[TOC-Frag] initBook: bookUrl=${book.bookUrl}, totalChapterNum=${book.totalChapterNum}, isLocal=${book.isLocal}")
        viewScope.launch {
            shouldAutoScrollToCurrent = true
            durChapterIndex = book.durChapterIndex
            upChapterList(null)
            AppLog.putReaderDebug("[TOC-Frag] initBook after upChapterList: adapter.itemCount=${adapter.itemCount}")
            // 如果数据库为空且不是本地书，可能正在渐进加载中，延迟重试
            if (chapterList.isNullOrEmpty() && !book.isLocal) {
                delay(2000)
                AppLog.putReaderDebug("[TOC-Frag] 延迟重试: adapter.itemCount=${adapter.itemCount}")
                if (chapterList.isNullOrEmpty()) {
                    upChapterList(null)
                    AppLog.putReaderDebug("[TOC-Frag] 重试后: adapter.itemCount=${adapter.itemCount}")
                }
            }
        }
    }

    private fun updateCurrentChapterInfo(book: Book) {
        val chapters = chapterList
        if (chapters.isNullOrEmpty()) {
            binding.tvCurrentChapterInfo.text =
                "${book.durChapterTitle}(${book.durChapterIndex + 1}/${book.simulatedTotalChapterNum()})"
            return
        }
        val chapterPosition = chapters.indexOfFirst { it.index == book.durChapterIndex }
        if (chapterPosition < 0) {
            binding.tvCurrentChapterInfo.text =
                "${book.durChapterTitle}(${book.durChapterIndex + 1}/${book.simulatedTotalChapterNum()})"
            return
        }
        val volumes = chapters.withIndex().filter { it.value.isVolume }
        val currentVolume = volumes.lastOrNull { it.index <= chapterPosition }
        if (currentVolume == null) {
            binding.tvCurrentChapterInfo.text =
                "${book.durChapterTitle}(${book.durChapterIndex + 1}/${book.simulatedTotalChapterNum()})"
            return
        }
        val nextVolumePosition = volumes.firstOrNull { it.index > currentVolume.index }?.index ?: chapters.size
        val chapterInVolumeIndex = chapters
            .subList(currentVolume.index + 1, chapterPosition + 1)
            .count { !it.isVolume }
            .coerceAtLeast(1)
        val chapterCountInVolume = chapters
            .subList(currentVolume.index + 1, nextVolumePosition)
            .count { !it.isVolume }
        val volumeTitle = currentVolume.value.title
        val totalProgress = "${book.durChapterIndex + 1}/${book.simulatedTotalChapterNum()}"
        val chapterTitle = book.durChapterTitle
        binding.tvCurrentChapterInfo.text =
            if (chapterTitle == currentVolume.value.title) {
                "$volumeTitle·$totalProgress"
            } else {
                "$volumeTitle·$chapterTitle·$totalProgress"
            }
    }

    private fun initCacheFileNames(book: Book) {
        viewScope.launch(IO) {
            val fileNames = BookHelp.getChapterFiles(book)
            withContext(Main) {
                adapter.cacheFileNames.clear()
                adapter.cacheFileNames.addAll(fileNames)
                adapter.notifyItemRangeChanged(0, adapter.itemCount, true)
            }
        }
    }

    override fun observeLiveBus() {
        observeEvent<Pair<Book, BookChapter>>(EventBus.SAVE_CONTENT) { (book, chapter) ->
            viewModel.bookData.value?.bookUrl?.let { bookUrl ->
                if (book.bookUrl == bookUrl) {
                    adapter.cacheFileNames.add(chapter.getFileName())
                    adapter.notifyChapterChanged(chapter.index)
                }
            }
        }
        observeEventSticky<String>(EventBus.TOC_PARTIAL_LOADED) { bookUrl ->
            AppLog.putReaderDebug("[TOC-Frag] 收到TOC_PARTIAL_LOADED事件: bookUrl=$bookUrl")
            if (viewModel.bookUrl == bookUrl) {
                binding.tvTocLoading.visible()
                upChapterList(null)
            }
        }
        observeEventSticky<String>(EventBus.TOC_LOAD_COMPLETE) { bookUrl ->
            if (viewModel.bookUrl == bookUrl) {
                binding.tvTocLoading.gone()
            }
        }
    }

    override fun upChapterList(searchKey: String?) {
        if (searchKey != null) query = searchKey.trim()
        loadJob?.cancel()
        loadJob = viewScope.launch {
            val currentBook = book
            val chapters = withContext(IO) {
                val isPartialLoadingBook = AppConfig.isTocPartialLoad &&
                        currentBook?.isLocal == false &&
                        !currentBook.readSimulating()
                val end = if (isPartialLoadingBook) {
                    Int.MAX_VALUE
                } else {
                    (currentBook?.simulatedTotalChapterNum() ?: Int.MAX_VALUE) - 1
                }
                AppLog.putReaderDebug("[TOC-Frag] upChapterList: bookUrl=${viewModel.bookUrl}, totalChapterNum=${currentBook?.totalChapterNum}, end=$end")
                appDb.bookChapterDao.getChapterList(viewModel.bookUrl, 0, end)
            }
            val updated = withContext(Default) { ChapterSearch.Catalog(chapters) }
            catalog = updated
            // 进度、缓存及视频分卷跳转始终基于完整目录。
            currentBook?.let {
                durChapterIndex = it.durChapterIndex
                updateCurrentChapterInfo(it)
                initCacheFileNames(it)
            }
            bindFilters(updated.counts)
            applySearch()
        }
    }

    override fun searchChapters(searchKey: String?) {
        query = searchKey.orEmpty().trim()
        applySearch()
    }

    private fun applySearch() {
        searchJob?.cancel()
        val source = catalog ?: return
        val filter = viewModel.chapterFilter
        val key = query
        searchJob = viewScope.launch {
            val results = if (filter == null && key.isEmpty()) null else withContext(Default) {
                source.search(filter, key)
            }
            binding.tvTocEmpty.isVisible = results?.isEmpty() == true
            adapter.setChapterItems(source.chapters, results)
        }
    }

    private fun bindFilters(counts: Map<Filter, Int>) = binding.run {
        tocFilterBar.isVisible = counts.isNotEmpty()
        tocFilters.removeAllViews()
        viewModel.chapterFilter = viewModel.chapterFilter?.takeIf { it in counts }
        for ((filter, count) in counts) {
            val label = when (filter) {
                Filter.IMAGE -> R.string.toc_filter_image
                Filter.VIDEO -> R.string.toc_filter_video
                Filter.EASTER_EGG -> R.string.toc_filter_easter_egg
                Filter.EXTRA -> R.string.toc_filter_extra
            }
            val chip = createFilterChip()
            chip.text = getString(label, count)
            chip.isChecked = viewModel.chapterFilter == filter
            chip.setOnClickListener {
                viewModel.chapterFilter = filter.takeIf { chip.isChecked }
                tocFilters.children.filterIsInstance<AppCompatCheckBox>().forEach { other ->
                    if (other !== chip) other.isChecked = false
                }
                applySearch()
            }
            tocFilters.addView(chip)
        }
    }

    private fun createFilterChip() = AppCompatCheckBox(requireContext()).apply {
        buttonDrawable = null
        gravity = Gravity.CENTER
        isSingleLine = true
        textSize = 13f
        minHeight = 48.dpToPx()
        minWidth = 48.dpToPx()
        setOnCheckedChangeListener { _, checked ->
            paint.isFakeBoldText = checked
            invalidate()
        }
        val textColor = context.getCompatColor(R.color.primaryText)
        setTextColor(textColor)
        val shape = Selector.shapeBuild()
            .setCornerRadius(16.dpToPx())
            .setStrokeWidth(1.dpToPx())
            .setDefaultBgColor(ColorUtils.adjustAlpha(textColor, 0.07f))
            .setCheckedBgColor(ColorUtils.adjustAlpha(context.accentColor, 0.18f))
            .setCheckedStrokeColor(context.accentColor)
            .setPressedBgColor(ColorUtils.adjustAlpha(context.accentColor, 0.25f))
            .setFocusedStrokeColor(textColor)
            .create()
        // 保留 48dp 点击区域，视觉上只占一行紧凑的标签。
        val x = 4.dpToPx()
        val y = 8.dpToPx()
        background = InsetDrawable(shape, x, y, x, y)
        setPadding(12.dpToPx(), y, 12.dpToPx(), y)
    }

    override fun onListChanged() {
        if (view == null) return
        viewScope.launch {
            val shouldAutoScroll = shouldAutoScrollToCurrent
            var targetPos = mLayoutManager.findFirstVisibleItemPosition().coerceAtLeast(0)
            if (shouldAutoScroll) {
                withContext(Default) {
                    adapter.getItems().forEachIndexed { index, bookChapter ->
                        if (bookChapter.index >= durChapterIndex) {
                            return@withContext
                        }
                        targetPos = index
                    }
                }
            }
            if (shouldAutoScroll) {
                mLayoutManager.scrollToPositionWithOffset(targetPos, 0)
                shouldAutoScrollToCurrent = false
            }
            adapter.upDisplayTitles(targetPos)
        }
    }

    override fun clearDisplayTitle() {
        adapter.clearDisplayTitle()
        adapter.upDisplayTitles(mLayoutManager.findFirstVisibleItemPosition())
    }

    override fun upAdapter() {
        adapter.notifyItemRangeChanged(0, adapter.itemCount)
    }

    override val scope: CoroutineScope
        get() = viewScope

    override val book: Book?
        get() = viewModel.bookData.value

    override val isLocalBook: Boolean
        get() = viewModel.bookData.value?.isLocal == true

    override fun durChapterIndex(): Int {
        return durChapterIndex
    }

    override fun openChapter(bookChapter: BookChapter) {
        activity?.run {
            if (book?.isVideo == true) {
                val volumes = arrayListOf<BookChapter>()
                chapterList?.forEach { chapter ->
                    if (chapter.isVolume) {
                        volumes.add(chapter)
                    }
                }
                var chapterInVolumeIndex = 0
                var durVolumeIndex = 0
                val chapters = chapterList
                val chapterPosition = chapters?.indexOfFirst { it.index == bookChapter.index } ?: -1
                if (volumes.isNotEmpty() && chapters != null && chapterPosition >= 0) {
                    for ((index, volume) in volumes.withIndex()) {
                        val volumePosition =
                            chapters.indexOfFirst { it.isVolume && it.index == volume.index }
                        if (volumePosition < 0 || volumePosition > chapterPosition) {
                            continue
                        }
                        val nextVolumePosition = volumes.getOrNull(index + 1)
                            ?.let { nextVolume ->
                                chapters.indexOfFirst {
                                    it.isVolume && it.index == nextVolume.index
                                }
                            }
                            ?.takeIf { it > volumePosition }
                            ?: chapters.size
                        if (chapterPosition < nextVolumePosition) {
                            durVolumeIndex = index
                            chapterInVolumeIndex = chapters
                                .subList(volumePosition + 1, chapterPosition + 1)
                                .count { !it.isVolume } - 1
                            if (chapterInVolumeIndex < 0) {
                                chapterInVolumeIndex = 0
                            }
                            break
                        }
                    }
                } else {
                    chapterInVolumeIndex = bookChapter.index
                }
                setResult(
                    RESULT_OK, Intent()
                        .putExtra("index", bookChapter.index)
                        .putExtra("chapterChanged", bookChapter.index != durChapterIndex)
                        .putExtra("durVolumeIndex", durVolumeIndex)
                        .putExtra("chapterInVolumeIndex", chapterInVolumeIndex)
                )
                finish()
                return@run
            }
            setResult(
                RESULT_OK, Intent()
                    .putExtra("index", bookChapter.index)
                    .putExtra("chapterChanged", bookChapter.index != durChapterIndex)
            )
            finish()
        }
    }

}
