package io.legado.app.ui.book.cacheSelector

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModelProvider
import io.legado.app.base.BaseComposeActivity
import io.legado.app.help.HelpDocManager
import io.legado.app.ui.file.HandleFileContract
import io.legado.app.ui.theme.setupLegadoComposeSystemBar
import io.legado.app.ui.widget.dialog.TextDialog
import io.legado.app.utils.showDialogFragment

/** 编辑缓存备份范围，并按统一主题配置系统栏。 */
class BookCacheSelectorActivity : BaseComposeActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, BookCacheSelectorActivity::class.java))
        }
    }

    private lateinit var viewModel: BookCacheSelectorViewModel

    private val selectExportDir = registerForActivityResult(HandleFileContract()) { result ->
        result.uri?.let { uri ->
            viewModel.exportSelectedBooks(this, uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 基类末尾会覆盖导航栏；重新应用统一配置以遵守沉浸开关和主题取色。
        setupLegadoComposeSystemBar()
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        viewModel = ViewModelProvider(this, BookCacheSelectorViewModelFactory)[BookCacheSelectorViewModel::class.java]
    }

    @Composable
    override fun ComposeContent() {
        BookCacheSelectorScreen(
            viewModel = viewModel,
            onBackClick = { finish() },
            onSaveClick = {
                viewModel.saveSelection()
                finish()
            },
            onExportClick = { selectExportDir.launch { mode = HandleFileContract.DIR } },
            onHelpClick = { showHelp() }
        )
    }

    private fun showHelp() {
        val content = HelpDocManager.loadDoc(assets, "bookCacheHelp")
        showDialogFragment(
            TextDialog(
                title = "书籍缓存备份机制",
                content = content,
                mode = TextDialog.Mode.MD,
                helpDocName = "bookCacheHelp"
            )
        )
    }
}

@Composable
fun BookCacheSelectorContent(
    onBackClick: () -> Unit,
    onSaveClick: () -> Unit,
    onExportClick: () -> Unit,
    onHelpClick: () -> Unit
) {
    BookCacheSelectorScreen(
        onBackClick = onBackClick,
        onSaveClick = onSaveClick,
        onExportClick = onExportClick,
        onHelpClick = onHelpClick
    )
}
