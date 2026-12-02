package io.legado.app.ui.book.read.paragraphReview

import android.app.Dialog
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.viewModels
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import io.legado.app.R
import io.legado.app.base.BaseDialogFragment
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.help.config.AppConfig
import io.legado.app.model.ParagraphReviewNavigator
import io.legado.app.model.ParagraphReviewLegacyHost
import io.legado.app.ui.theme.AppDimens
import io.legado.app.ui.theme.LegadoTheme
import kotlin.math.roundToInt

/**
 * 阅读页上的只读段评面板。arguments 只保存进程内 token，不复制书源脚本或登录数据。
 *
 * 手工 Factory 沿用现有 ParagraphReviewActivity 的 gateway 边界；本次仅替换窗口宿主，
 * 不扩展依赖注入或协议。窗口使用 BottomSheetDialog，让阅读页保留在面板后方。
 */
class ParagraphReviewDialogFragment : BaseDialogFragment(R.layout.dialog_recycler_view) {
    private var token: String? = null
    private var retained = false
    private var gateway: ParagraphReviewGateway? = null
    private var diagnosticContext = ""
    private var settingsLocator: io.legado.app.domain.model.ParagraphReviewLocator? = null
    private var observedDecor: View? = null
    private val windowLayoutListener = View.OnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) applySheetHeight(bottom - top)
    }
    private val viewModel by viewModels<ParagraphReviewViewModel> {
        val pageDiagnosticContext = diagnosticContext
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                ParagraphReviewViewModel(checkNotNull(gateway)) { message, error ->
                    AppLog.put("AppTag.ParagraphReview: $pageDiagnosticContext $message", error)
                } as T
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        token = arguments?.getString(ParagraphReviewNavigator.EXTRA_TOKEN)
        token?.let { key ->
            ParagraphReviewNavigator.retain(key)?.let { locator ->
                retained = true
                settingsLocator = locator
                diagnosticContext = locator.diagnosticContext("load")
                gateway = ParagraphReviewNavigator.gateway(key)
            }
        }
        // Start IO-backed first-page loading during Fragment creation, before Compose composition.
        if (gateway != null) viewModel
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        BottomSheetDialog(requireContext(), theme).apply {
            setCanceledOnTouchOutside(true)
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    override fun onFragmentCreated(view: View, savedInstanceState: Bundle?) {
        // BaseDialogFragment 给根 View 预设主题底色；清掉它，让 Compose 的上圆角露出阅读页。
        view.setBackgroundColor(Color.TRANSPARENT)
        if (gateway == null) return
        (view as ComposeView).setContent {
            LegadoTheme {
                ParagraphReviewRoute(
                    viewModel = viewModel,
                    locator = settingsLocator,
                    onBack = { dismiss() },
                    onLegacy = {
                        if (token?.let(ParagraphReviewNavigator::openLegacy) != true) {
                            Toast.makeText(requireContext(), getString(R.string.native_paragraph_review_reader_closed),
                                Toast.LENGTH_SHORT).show()
                        }
                        dismiss()
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (gateway == null) {
            // 进程重建后 token 不可恢复；关闭空面板，不重放书源操作。
            dismissAllowingStateLoss()
            return
        }
        val bottomDialog = dialog as? BottomSheetDialog ?: return
        bottomDialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            if (AppConfig.isEInkMode) {
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
            } else {
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(AppDimens.paragraphReviewSheetDimAmount)
            }
        }
        // 阅读页自行处理旋转配置，不会重走 onStart；使用实际布局高度跟随旋转和多窗尺寸。
        val decor = requireActivity().window.decorView
        stopObservingWindow()
        observedDecor = decor
        decor.addOnLayoutChangeListener(windowLayoutListener)
        applySheetHeight(decor.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels)
    }

    private fun applySheetHeight(availableHeight: Int) {
        if (availableHeight <= 0) return
        val bottomDialog = dialog as? BottomSheetDialog ?: return
        val sheet = bottomDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?: return
        val panelHeight = (availableHeight * AppDimens.paragraphReviewSheetHeightFraction).roundToInt()
        if (sheet.layoutParams.height != panelHeight) {
            sheet.layoutParams = sheet.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = panelHeight
            }
        }
        sheet.setBackgroundColor(Color.TRANSPARENT)
        // 阴影由卡片自己控制；窗口宿主保持透明，墨水屏也不产生额外阴影。
        sheet.elevation = 0f
        bottomDialog.behavior.apply {
            isHideable = true
            // Compose owns nested scrolling: native dragging cannot inspect LazyColumn's position.
            isDraggable = false
            skipCollapsed = true
            isFitToContents = true
            maxHeight = panelHeight
            peekHeight = panelHeight
            state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    override fun onResume() {
        super.onResume()
        // 配置重建保留 token，但旧 Activity 已销毁；只绑定仍展示同一章节的阅读宿主。
        val host = activity as? ParagraphReviewLegacyHost
        if (host != null) token?.let { ParagraphReviewNavigator.rebind(it, host) }
        // 基类的墨水屏 ON_START 回调可能重设根背景和 padding；圆角统一交给 Compose。
        view?.apply {
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
        }
    }

    override fun onStop() {
        stopObservingWindow()
        super.onStop()
    }

    override fun onDestroyView() {
        stopObservingWindow()
        super.onDestroyView()
    }

    private fun stopObservingWindow() {
        observedDecor?.removeOnLayoutChangeListener(windowLayoutListener)
        observedDecor = null
    }

    override fun onDestroy() {
        if (retained) {
            token?.let { ParagraphReviewNavigator.release(it, activity?.isChangingConfigurations == true) }
            retained = false
        }
        super.onDestroy()
    }

    companion object {
        const val TAG = "ParagraphReviewDialog"

        /** Navigator 持有进程内 opaque token；面板启动后由 ViewModel 加载首屏并处理失败回退。 */
        fun newInstance(token: String) = ParagraphReviewDialogFragment().apply {
            arguments = Bundle().apply { putString(ParagraphReviewNavigator.EXTRA_TOKEN, token) }
        }
    }
}
