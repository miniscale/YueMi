package io.legado.app.ui.urlRecord

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import dagger.hilt.android.AndroidEntryPoint
import io.legado.app.base.BaseComposeActivity
import io.legado.app.constant.PreferKey
import io.legado.app.data.appDb
import io.legado.app.data.repository.UrlRecordRepository
import io.legado.app.di.AppVersionInfo
import io.legado.app.help.config.AppConfig
import io.legado.app.utils.putPrefBoolean
import javax.inject.Inject

/** 保留现有Activity注入；记录页依赖通过Factory组装，避免ViewModel持有平台服务。 */
@AndroidEntryPoint
class UrlRecordActivity : BaseComposeActivity() {
    @Inject lateinit var appVersionInfo: AppVersionInfo

    private val recordViewModel by viewModels<UrlRecordViewModel> {
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(UrlRecordViewModel::class.java))
                return UrlRecordViewModel(
                    UrlRecordRepository(appDb.urlRecordDao),
                    AppConfig.recordUrl,
                    { enabled ->
                        AppConfig.recordUrl = enabled
                        application.putPrefBoolean(PreferKey.recordUrl, enabled)
                    },
                    { operation, error -> android.util.Log.e("AppTag.UrlRecord", operation, error) }
                ) as T
            }
        }
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        android.util.Log.d("AppTag.UrlRecord", "AppVersion: ${appVersionInfo.displayVersion}, channel: ${appVersionInfo.channel}")
    }

    override fun onStart() {
        super.onStart()
        recordViewModel.setVisible(true)
    }

    override fun onStop() {
        recordViewModel.setVisible(false)
        super.onStop()
    }

    @Composable
    override fun ComposeContent() {
        UrlRecordScreen(viewModel = recordViewModel, onBackClick = { finish() })
    }
}