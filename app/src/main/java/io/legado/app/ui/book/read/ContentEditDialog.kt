package io.legado.app.ui.book.read

import android.app.Application
import android.content.DialogInterface
import android.view.MenuItem
import androidx.core.widget.addTextChangedListener
import androidx.fragment.app.viewModels
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.lifecycleScope
import io.legado.app.R
import io.legado.app.base.BaseViewModel
import io.legado.app.data.appDb
import io.legado.app.data.entities.BookChapter
import io.legado.app.databinding.DialogEditTextBinding
import io.legado.app.help.book.BookHelp
import io.legado.app.help.book.ContentProcessor
import io.legado.app.help.book.isLocal
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.lib.dialogs.alert
import io.legado.app.model.ReadBook
import io.legado.app.model.webBook.WebBook
import io.legado.app.ui.widget.dialog.BaseContentEditDialog
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 书籍正文内容编辑
 */
class ContentEditDialog : BaseContentEditDialog() {

    val viewModel by viewModels<ContentEditViewModel>()
    private var hideImages = AppConfig.contentEditHideImages
    private var editorDocument = ImageTagEditorDocument("")
    private var updatingEditor = false

    override fun setupContentView() {
        binding.contentView.addTextChangedListener(
            onTextChanged = { text, start, before, count ->
                if (hideImages && !updatingEditor) {
                    editorDocument.replace(
                        start, start + before, text?.subSequence(start, start + count)?.toString().orEmpty(),
                    )
                }
            },
            afterTextChanged = { text ->
                if (!updatingEditor) {
                    val input = text?.toString().orEmpty()
                    if (hideImages && input != editorDocument.text) {
                        // 按光标前实际隐藏的长度映射；光标后的图片不应把光标推向文本开头。
                        val projection = ImageTagEditorDocument(input)
                        val selection = binding.contentView.selectionStart.coerceIn(0, input.length)
                        showEditorText(editorDocument.text, projection.visibleOffset(selection))
                    }
                    refreshSearch()
                }
            },
        )
    }

    override fun getEditorContent(): String =
        if (hideImages) editorDocument.source else super.getEditorContent()

    override fun setEditorContent(content: String) {
        editorDocument = ImageTagEditorDocument(content)
        showEditorText(if (hideImages) editorDocument.text else content, 0)
    }

    private fun showEditorText(text: String, selection: Int) {
        updatingEditor = true
        try {
            binding.contentView.setText(text)
            binding.contentView.setSelection(selection.coerceIn(0, text.length))
        } finally {
            updatingEditor = false
        }
        refreshSearch()
    }

    override fun getTitle(): CharSequence {
        return ReadBook.curTextChapter?.title ?: getString(R.string.edit_content)
    }

    override fun getSourceType(): String = "chapterContent"

    override fun getSourceKey(): String = ReadBook.book?.bookUrl ?: ""

    override fun onContentReady() {
        binding.toolBar.menu.findItem(R.id.menu_hide_images)?.apply {
            isVisible = true
            isChecked = hideImages
        }
        // 点击标题编辑章节名
        binding.toolBar.setOnClickListener {
            lifecycleScope.launch {
                val book = ReadBook.book ?: return@launch
                val chapter = withContext(IO) {
                    appDb.bookChapterDao.getChapter(book.bookUrl, ReadBook.durChapterIndex)
                } ?: return@launch
                editTitle(chapter)
            }
        }
        // 加载状态指示器
        viewModel.loadStateLiveData.observe(viewLifecycleOwner) { loading ->
            if (loading) binding.rlLoading.visible() else binding.rlLoading.gone()
        }
        // 异步加载章节内容
        viewModel.initContent { content ->
            setEditorContent(content)
            binding.contentView.post {
                binding.contentView.apply {
                    val pageText = ReadBook.curTextChapter
                        ?.getPage(ReadBook.durPageIndex)
                        ?.text
                        .orEmpty()
                    val sourceOffset = editorDocument.sourceOffsetForPage(pageText, ReadBook.durChapterPos)
                    val offset = (if (hideImages) editorDocument.visibleOffset(sourceOffset) else sourceOffset)
                        .coerceIn(0, text.length)
                    // IME 展开会自动滚向光标，页首定位必须同步移动光标。
                    setSelection(offset)
                    val lineIndex = layout.getLineForOffset(offset)
                    val lineHeight = layout.getLineTop(lineIndex)
                    scrollTo(0, lineHeight)
                }
            }
        }
    }

    override fun onMenuItemClick(item: MenuItem) {
        if (item.itemId != R.id.menu_hide_images) return

        val selection = binding.contentView.selectionStart.coerceAtLeast(0)
        val sourceSelection = if (hideImages) editorDocument.sourceOffset(selection) else selection
        val source = getEditorContent()
        hideImages = !hideImages
        item.isChecked = hideImages
        AppConfig.contentEditHideImages = hideImages
        editorDocument = ImageTagEditorDocument(source)
        showEditorText(
            if (hideImages) editorDocument.text else source,
            if (hideImages) editorDocument.visibleOffset(sourceSelection) else sourceSelection,
        )
    }

    override fun onSave(content: String): Boolean {
        // 内容未变化时不保存，避免覆盖缓存
        if (content == viewModel.content) {
            return true
        }
        Coroutine.async {
            val book = ReadBook.book ?: return@async
            val chapter = appDb.bookChapterDao
                .getChapter(book.bookUrl, ReadBook.durChapterIndex)
                ?: return@async
            BookHelp.saveText(book, chapter, content)
            ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
        }
        return true
    }

    override fun onReset() {
        viewModel.initContent(true) { content ->
            setEditorContent(content)
            ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
        }
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        // 取消时自动保存
        val content = getEditorContent()
        if (content != viewModel.content) {
            Coroutine.async {
                val book = ReadBook.book ?: return@async
                val chapter = appDb.bookChapterDao
                    .getChapter(book.bookUrl, ReadBook.durChapterIndex)
                    ?: return@async
                BookHelp.saveText(book, chapter, content)
                ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
            }
        }
    }

    private fun editTitle(chapter: BookChapter) {
        alert {
            setTitle(R.string.edit)
            val alertBinding = DialogEditTextBinding.inflate(layoutInflater)
            alertBinding.editView.setText(chapter.title)
            setCustomView(alertBinding.root)
            okButton {
                chapter.title = alertBinding.editView.text.toString()
                lifecycleScope.launch {
                    withContext(IO) {
                        chapter.update()
                    }
                    binding.toolBar.title = chapter.getDisplayTitle()
                    ReadBook.loadContent(ReadBook.durChapterIndex, resetPageOffset = false)
                }
            }
        }
    }

    class ContentEditViewModel(application: Application) : BaseViewModel(application) {
        val loadStateLiveData = MutableLiveData<Boolean>()
        var content: String? = null

        fun initContent(reset: Boolean = false, success: (String) -> Unit) {
            execute {
                val book = ReadBook.book ?: return@execute null
                val chapter = appDb.bookChapterDao
                    .getChapter(book.bookUrl, ReadBook.durChapterIndex)
                    ?: return@execute null

                if (reset) {
                    content = null
                    BookHelp.delContent(book, chapter)
                    if (!book.isLocal) ReadBook.bookSource?.let { bookSource ->
                        WebBook.getContentAwait(bookSource, book, chapter)
                    }
                }

                // 懒加载书源且当前章节未完全加载，提示用户稍后编辑
                val bookSource = ReadBook.bookSource
                if (bookSource != null && bookSource.nextPageLazyLoad) {
                    val textChapter = ReadBook.curTextChapter
                    if (textChapter != null
                        && textChapter.chapter.index == chapter.index
                        && !textChapter.isFullyLoaded()
                    ) {
                        return@execute "[已开启下一页懒加载，加载完成后可编辑]"
                    }
                }

                // 从缓存文件读取（懒加载完成后已保存完整内容）
                return@execute content ?: let {
                    val contentProcessor = ContentProcessor.get(book.name, book.origin)
                    val cachedContent = BookHelp.getContent(book, chapter) ?: return@let null
                    contentProcessor.getContent(book, chapter, cachedContent, includeTitle = false)
                        .toString()
                }
            }.onStart {
                loadStateLiveData.postValue(true)
            }.onSuccess {
                content = it
                success.invoke(it ?: "")
            }.onFinally {
                loadStateLiveData.postValue(false)
            }
        }
    }
}
