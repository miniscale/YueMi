package io.legado.app.api.controller

import io.legado.app.api.ReturnData
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonArray

/** 保留输入顺序和重复项；仅解析错误转为响应，批量持久化异常继续向上传递。 */
internal inline fun <reified T> saveJsonArray(
    postData: String?,
    emptyDataMessage: String,
    isValid: (T) -> Boolean,
    persist: (List<T>) -> Unit,
): ReturnData {
    postData ?: return ReturnData().setErrorMsg(emptyDataMessage)
    val sources = GSON.fromJsonArray<T>(postData).getOrNull()
    if (sources.isNullOrEmpty()) return ReturnData().setErrorMsg("转换源失败")
    val validSources = sources.filter(isValid)
    // 保留单次 DAO 批量事务边界；全无效列表成功返回空集合且不写入。
    if (validSources.isNotEmpty()) persist(validSources)
    return ReturnData().setData(validSources)
}
