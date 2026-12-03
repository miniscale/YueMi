package io.legado.app.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.base.BaseDialogFragment
import io.legado.app.model.ImageProvider
import io.legado.app.model.ReadBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.image.AppImagePreviewContent
import io.legado.app.ui.widget.components.image.AppImagePreviewSource
import io.legado.app.ui.widget.components.image.configureAppImagePreviewWindow

/**
 * 为既有图片预览调用方保留可恢复的入口。
 *
 * 由此 Fragment 独占对话框窗口；阅读会话文件与位图缓存快照在此适配，
 * 使共享图片预览引擎无需依赖阅读功能模块。
 */
class PhotoDialog() : BaseDialogFragment(0, adaptationSoftKeyboard = true) {

    constructor(src: String, sourceOrigin: String? = null, isBook: Boolean = false) : this() {
        arguments = Bundle().apply {
            putString("src", src)
            putString("sourceOrigin", sourceOrigin)
            putBoolean("isBook", isBook)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val src = arguments?.getString("src").orEmpty()
        // 在建视图时捕获阅读书籍，后续文件查找与导出复用同一对象，避免随阅读器切书改变来源。
        val book = if (arguments?.getBoolean("isBook") == true) ReadBook.book else null
        val source = AppImagePreviewSource(
            sourceOrigin = arguments?.getString("sourceOrigin"),
            localFile = { url -> book?.let { ImageProvider.previewFile(it, url) } },
            snapshot = { url, destination ->
                ImageProvider.writePreviewSnapshot(book, url, destination)
            },
        )
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                LegadoTheme {
                    AppImagePreviewContent(
                        imageUrl = src,
                        source = source,
                        onDismiss = { dismiss() },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { window ->
            configureAppImagePreviewWindow(window)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) = Unit
}
