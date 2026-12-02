package io.legado.app.api.controller

import io.legado.app.api.ReturnData
import io.legado.app.utils.GSON
import io.legado.app.utils.fromJsonObject

/** Decodes one JSON entity while keeping validation and persistence failures visible to callers. */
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
