package io.legado.app.api.controller

import fi.iki.elonen.NanoHTTPD

/** 接收一个请求引用；构建失败时释放，成功时由 NanoHTTPD 响应关闭归档流。 */
internal fun WebBackupArchive.createDownloadResponse(): NanoHTTPD.Response {
    val stream = try {
        openStream()
    } catch (error: Throwable) {
        release()
        throw error
    }
    try {
        return NanoHTTPD.newFixedLengthResponse(
            NanoHTTPD.Response.Status.OK,
            "application/zip",
            stream,
            length(),
        ).apply {
            addHeader("Content-Disposition", "attachment; filename=\"backup.zip\"")
        }
    } catch (error: Throwable) {
        stream.close()
        throw error
    }
}
