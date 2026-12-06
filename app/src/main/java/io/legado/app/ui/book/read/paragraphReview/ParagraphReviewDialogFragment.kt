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
    private var observedSheetContainer: View? = null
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
        // 在 Fragment 创建时触发 ViewModel 的首屏加载，早于 Compose 组合。
        if (gateway != null) viewModel
    }

    @Suppress("DEPRECATION")
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
        BottomSheetDialog(requireContext(), theme).apply {
            // 与非原生段评保持一致：独立弹窗也继承阅读页的系统栏沉浸状态和布局范围。
            window?.let { window ->
                window.decorView.systemUiVisibility = activity?.window?.decorView?.systemUiVisibility ?: 0
                window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            }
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
        // 弹窗与阅读页是两个窗口，系统栏或兼容运行环境下的可用高度可能不同。
        // 跟随面板自己的布局容器，既能响应旋转和多窗，也不会借用阅读页的坐标系。
        val sheet = bottomDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?: return
        val container = sheet.parent as? View ?: return
        stopObservingWindow()
        observedSheetContainer = container
        container.addOnLayoutChangeListener(windowLayoutListener)
        // 首次尚未布局时等待监听回调，不用物理屏幕高度代替弹窗的实际可用高度。
        applySheetHeight(container.height)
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
            // 原生拖动无法判断 LazyColumn 的位置，禁用后由 Compose 根据列表滚动位置处理下拉关闭。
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
        observedSheetContainer?.removeOnLayoutChangeListener(windowLayoutListener)
        observedSheetContainer = null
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
