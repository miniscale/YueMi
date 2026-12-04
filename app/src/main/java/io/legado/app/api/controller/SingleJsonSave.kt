package io.legado.app.api.controller

import io.legado.app.api.ReturnData
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/** 解析单个 JSON 实体：解析失败写入返回结果，成功回调抛出的校验或持久化异常继续向上传递。 */
internal inline fun <reified T> saveJsonObject(
    postData: String?,
    parseErrorMessage: (Throwable) -> String,
    onSuccess: (T, ReturnData) -> Unit
): ReturnData {
    val returnData = ReturnData()
    if (postData == null) return returnData.setErrorMsg("数据不能为空")
    GSON.fromJsonObject<T>(postData)
        .onFailure { returnData.setErrorMsg(parseErrorMessage(it)) }
        .onSuccess { onSuccess(it, returnData) }
    return returnData
}
