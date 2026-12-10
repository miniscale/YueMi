package io.legado.app.ui.association

import android.app.Application
import androidx.lifecycle.MutableLiveData
import io.legado.app.base.BaseViewModel
import io.legado.app.constant.AppLog
import io.legado.app.data.appDb
import io.legado.app.data.entities.DictRule
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray
import io.legado.app.utils.fromJsonObject

/** 字典按名称查重；同名规则即使内容不同也默认不覆盖。 */
internal fun dictImportCandidate(
    incoming: DictRule,
    findByName: (String) -> DictRule?,
): ImportCandidate<DictRule> {
    val existing = findByName(incoming.name)
    return ImportCandidate(incoming, existing, existing == null)
}

/** 字典规则导入：按名称识别本地规则，已有规则默认不覆盖。 */
class ImportDictRuleViewModel(app: Application) : BaseViewModel(app) {
    val errorLiveData = MutableLiveData<String>()
    val successLiveData = MutableLiveData<Int>()
    val candidates = arrayListOf<ImportCandidate<DictRule>>()
    val isSelectAll: Boolean get() = candidates.all { it.selected }
    val selectCount: Int get() = candidates.count { it.selected }

    fun importSelect(finally: () -> Unit) {
        executeLazy {
            appDb.dictRuleDao.insert(*candidates.filter { it.selected }.map { it.source }.toTypedArray())
        }.onFinally { finally.invoke() }.start()
    }

    fun importSource(text: String) {
        executeLazy {
            ImportInputReader.default().read(text.trim(),
                parseObject = { listOf(GSON.fromJsonObject<DictRule>(it).getOrThrow()) },
                parseArray = { GSON.fromJsonArray<DictRule>(it).getOrThrow() },
            ).map { incoming ->
                dictImportCandidate(incoming) { appDb.dictRuleDao.getByName(it) }
            }
        }.onError {
            errorLiveData.postValue("ImportError:${it.localizedMessage}")
            AppLog.put("ImportError:${it.localizedMessage}", it, dialogName = "导入字典规则")
        }.onSuccess {
            candidates.clear()
            candidates.addAll(it)
            successLiveData.value = candidates.size
        }.start()
    }
}