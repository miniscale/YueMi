package io.legado.app.ui.association

import android.app.Application
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.HttpTTS

/** 朗读引擎按 ID 查重；同版本或旧版默认不覆盖，与名称是否相同无关。 */
internal fun ttsImportCandidate(
    incoming: HttpTTS,
    findById: (Long) -> HttpTTS?,
): ImportCandidate<HttpTTS> {
    val existing = findById(incoming.id)
    return ImportCandidate(incoming, existing,
        existing == null || existing.lastUpdateTime < incoming.lastUpdateTime)
}

/** HTTP 朗读引擎导入：按 ID 查重，仅新版默认覆盖已有引擎。 */
class ImportHttpTtsViewModel(app: Application) : BaseViewModel(app) {
    val errorLiveData = MutableLiveData<String>()
    val successLiveData = MutableLiveData<Int>()
    val candidates = arrayListOf<ImportCandidate<HttpTTS>>()
    val isSelectAll: Boolean get() = candidates.all { it.selected }
    val selectCount: Int get() = candidates.count { it.selected }

    fun importSelect(finally: () -> Unit) {
        executeLazy {
            appDb.httpTTSDao.insert(*candidates.filter { it.selected }.map { it.source }.toTypedArray())
        }.onFinally { finally.invoke() }.start()
    }

    fun importSource(text: String) {
        executeLazy {
            ImportInputReader.default().read(text.trim(),
                parseObject = { listOf(HttpTTS.fromJson(it).getOrThrow()) },
                parseArray = { HttpTTS.fromJsonArray(it).getOrThrow() },
            ).map { incoming ->
                ttsImportCandidate(incoming) { appDb.httpTTSDao.get(it) }
            }
        }.onError {
            errorLiveData.postValue("ImportError:${it.localizedMessage}")
            AppLog.put("ImportError:${it.localizedMessage}", it, dialogName = "导入HTTP朗读引擎")
        }.onSuccess {
            candidates.clear()
            candidates.addAll(it)
            successLiveData.value = candidates.size
        }.start()
    }
}