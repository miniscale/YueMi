package io.legado.app.ui.association

import androidx.core.net.toUri
import io.legado.app.R
import io.legado.app.constant.AppConst
import io.legado.app.exception.NoStackTraceException
import io.legado.app.help.http.decompressed
import io.legado.app.help.http.newCallResponseBody
import io.legado.app.help.http.okHttpClient
import io.legado.app.help.http.text
import io.legado.app.utils.isAbsUrl
import io.legado.app.utils.isJsonArray
import io.legado.app.utils.isJsonObject
import io.legado.app.utils.isUri
import io.legado.app.utils.readText
import splitties.init.appCtx

/** 一条候选同时持有导入值、本地值和选择状态，避免平行列表错位。 */
data class ImportCandidate<T>(var source: T, val existing: T?, var selected: Boolean)

/**
 * 字典与 HTTP 朗读引擎共用的输入读取边界；类型解析和查重仍由各自调用方负责。
 * 读取器通过参数替换传输，测试无需 Android 或真实网络。
 */
internal class ImportInputReader(
    private val readUrl: suspend (String, Boolean) -> String,
    private val readUri: suspend (String) -> String,
    private val wrongFormat: () -> Exception,
) {
    suspend fun <T> read(
        text: String,
        parseObject: (String) -> List<T>,
        parseArray: (String) -> List<T>,
    ): List<T> = when {
        text.isJsonObject() -> parseObject(text)
        text.isJsonArray() -> parseArray(text)
        text.isAbsUrl() -> {
            val withoutUa = text.endsWith(WITHOUT_UA)
            val url = if (withoutUa) text.substringBeforeLast(WITHOUT_UA) else text
            read(readUrl(url, withoutUa), parseObject, parseArray)
        }
        text.isUri() -> read(readUri(text), parseObject, parseArray)
        else -> throw wrongFormat()
    }

    companion object {
        private const val WITHOUT_UA = "#requestWithoutUA"

        fun default() = ImportInputReader(
            readUrl = { address, withoutUa ->
                okHttpClient.newCallResponseBody {
                    url(address)
                    if (withoutUa) header(AppConst.UA_NAME, "null")
                }.decompressed().text()
            },
            readUri = { it.toUri().readText(appCtx) },
            wrongFormat = { NoStackTraceException(appCtx.getString(R.string.wrong_format)) },
        )
    }
}
