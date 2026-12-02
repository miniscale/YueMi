package io.legado.app.ui.widget.dialog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import io.legado.app.base.BaseDialogFragment
import io.legado.app.help.book.BookHelp
import io.legado.app.model.ImageProvider
import io.legado.app.model.NativeReviewCard
import io.legado.app.model.ReadBook
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.image.AppImagePreviewContent
import io.legado.app.ui.widget.components.image.AppImagePreviewSource
import io.legado.app.ui.widget.components.image.configureAppImagePreviewWindow

/**
 * Restorable entry point for existing image-preview callers.
 *
 * This Fragment supplies the only dialog window. Reading-session files and bitmap-cache snapshots
 * are adapted here so the shared image engine has no dependency on the reading feature.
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
        val book = if (arguments?.getBoolean("isBook") == true) ReadBook.book else null
        val source = AppImagePreviewSource(
            sourceOrigin = arguments?.getString("sourceOrigin"),
            localFile = { url ->
                book?.let {
                    if (NativeReviewCard.isNativeSource(url)) {
                        // Native cards use style-aware cache keys, not the virtual source URL.
                        ImageProvider.cacheImage(it, url, null)
                    } else {
                        BookHelp.getImage(it, url)
                    }
                }
            },
            snapshot = { url, destination -> ImageProvider.writeSnapshot(url, destination) },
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
