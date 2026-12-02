package io.legado.app.api.controller

import io.legado.app.api.ReturnData
import io.legado.app.constant.EventBus
import io.legado.app.help.config.NativeReviewCardSettings
import io.legado.app.model.ImageProvider
import io.legado.app.utils.postEvent

/** 将 Web 编辑限制在正文卡片快照内，共用手机端的严格校验、原子持久化及版本冲突保护。 */
object ReviewCardSettingsController {
    internal interface Backend {
        fun retryLoad(): NativeReviewCardSettings.Snapshot
        fun loadError(): String?
        fun apply(expectedRevision: Long, draft: NativeReviewCardSettings.Snapshot): NativeReviewCardSettings.ApplyResult
        fun notifyApplied()
    }

    /** 注入存储边界，使接口失败路径可在 JVM 中验证而不依赖全局 Android 状态。 */
    internal class Endpoint(private val backend: Backend) {
        fun get(): ReturnData = try {
            val snapshot = backend.retryLoad()
            val error = backend.loadError()
            if (error != null) ReturnData().setErrorMsg("卡片设置加载失败：$error")
            // JSON 以字符串传输，防止浏览器把 Long revision 舍入后破坏并发保护。
            else ReturnData().setData(snapshot.toJson())
        } catch (error: Exception) {
            ReturnData().setErrorMsg("卡片设置加载失败：${error.localizedMessage}")
        }

        fun save(postData: String?): ReturnData {
            val draft = postData?.let(NativeReviewCardSettings::decode)
                ?: return ReturnData().setErrorMsg("卡片设置格式无效，未修改当前配置")
            val result = try {
                backend.apply(draft.revision, draft)
            } catch (error: Exception) {
                return ReturnData().setErrorMsg("卡片设置保存失败：${error.localizedMessage}")
            }
            return when (result) {
                is NativeReviewCardSettings.ApplyResult.Success -> {
                    try {
                        backend.notifyApplied()
                        ReturnData().setData(result.snapshot.toJson())
                    } catch (error: Exception) {
                        ReturnData().setErrorMsg("设置已保存，但阅读页刷新失败，请重新读取：${error.localizedMessage}")
                    }
                }
                is NativeReviewCardSettings.ApplyResult.Conflict -> ReturnData().setErrorMsg(
                    "卡片设置已由其他入口更新，请重新读取后再保存（当前版本 ${result.current.revision}）"
                )
                is NativeReviewCardSettings.ApplyResult.Failure -> ReturnData().setErrorMsg(
                    "卡片设置保存失败：${result.message}，当前配置未修改"
                )
            }
        }
    }

    private val endpoint = Endpoint(object : Backend {
        override fun retryLoad() = NativeReviewCardSettings.retryLoad()
        override fun loadError() = NativeReviewCardSettings.loadError()
        override fun apply(expectedRevision: Long, draft: NativeReviewCardSettings.Snapshot) =
            NativeReviewCardSettings.apply(expectedRevision, draft)
        override fun notifyApplied() {
            ImageProvider.clear()
            postEvent(EventBus.UP_CONFIG, arrayListOf(5))
        }
    })

    /** 读取完整快照；加载失败时不向网页提供可编辑的临时回退值。 */
    fun getReviewCardSettings(): ReturnData = endpoint.get()

    /** 严格接收完整快照；成功后刷新正文，不清除手机端未应用的独立草稿。 */
    fun saveReviewCardSettings(postData: String?): ReturnData = endpoint.save(postData)
}
