package io.legado.app.ui.book.read.paragraphReview

import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.AppLog
import io.legado.app.domain.gateway.ParagraphReviewGateway
import io.legado.app.model.ParagraphReviewNavigator

/**
 * Token-only host for the read-only native paragraph review route.
 * The project currently constructs dependencies manually through ParagraphReviewNavigator.gateway;
 * no Hilt migration issue or schedule has been assigned.
 */
class ParagraphReviewActivity : BaseComposeActivity() {
    private var token: String? = null
    private var retained = false
    private var gateway: ParagraphReviewGateway? = null
    private var diagnosticContext = ""
    private var settingsLocator: io.legado.app.domain.model.ParagraphReviewLocator? = null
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
        token = intent.getStringExtra(ParagraphReviewNavigator.EXTRA_TOKEN)
        token?.let {
            val locator = ParagraphReviewNavigator.retain(it)
            retained = locator != null
            if (locator != null) {
                settingsLocator = locator
                diagnosticContext = locator.diagnosticContext("load")
                gateway = ParagraphReviewNavigator.gateway(it)
            }
        }
        super.onCreate(savedInstanceState)
        if (gateway == null) finish()
    }

    @Composable
    override fun ComposeContent() {
        if (gateway == null) return
        ParagraphReviewRoute(
            viewModel = viewModel,
            locator = settingsLocator,
            onBack = { finish() },
            onLegacy = {
                if (token?.let(ParagraphReviewNavigator::openLegacy) != true) {
                    Toast.makeText(this, getString(io.legado.app.R.string.native_paragraph_review_reader_closed), Toast.LENGTH_SHORT).show()
                }
                finish()
            },
        )
    }

    override fun onDestroy() {
        if (retained) token?.let { ParagraphReviewNavigator.release(it, isChangingConfigurations) }
        super.onDestroy()
    }
}
