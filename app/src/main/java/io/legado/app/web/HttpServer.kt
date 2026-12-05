package io.legado.app.web

import android.graphics.Bitmap
import fi.iki.elonen.NanoHTTPD
import io.legado.app.api.ReturnData
import io.legado.app.api.controller.BackupController
import io.legado.app.api.controller.BookController
import io.legado.app.api.controller.ParagraphReviewController
import io.legado.app.api.controller.BookSourceController
import io.legado.app.api.controller.ReviewCardSettingsController
import io.legado.app.api.controller.ReplaceRuleController
import io.legado.app.api.controller.RssSourceController
import io.legado.app.constant.ReadConstants
import io.legado.app.help.config.AppConfig
import io.legado.app.help.coroutine.Coroutine
import io.legado.app.service.WebService
import io.legado.app.utils.GSON
import io.legado.app.utils.LogUtils
import io.legado.app.utils.stackTraceStr
import io.legado.app.web.utils.AssetsWeb
import kotlinx.coroutines.runBlocking
import okio.Pipe
import okio.buffer
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class HttpServer(port: Int) : NanoHTTPD(port) {
    private val assetsWeb = AssetsWeb("web")

    private val apiPaths = setOf(
        "/getBookSource", "/getBookSources",
        "/getBookshelf", "/getBookshelfGroups", "/getChapterList", "/refreshToc", "/getBookContent",
        "/cover", "/image", "/getReadConfig",
        "/getReviewCardSettings", "/saveReviewCardSettings", "/getParagraphReviews",
        "/getRssSource", "/getRssSources",
        "/getReplaceRules", "/backupPreview", "/backup", "/backup/",
        "/saveBookSource", "/saveBookSources", "/deleteBookSources",
        "/saveBook", "/deleteBook", "/saveBookProgress", "/addLocalBook", "/saveReadConfig",
        "/saveRssSource", "/saveRssSources", "/deleteRssSources",
        "/saveReplaceRule", "/deleteReplaceRule", "/testReplaceRule"
    )

    private fun isApiRequest(uri: String): Boolean = uri in apiPaths

    private fun checkAuth(session: IHTTPSession): Response? {
        if (WebServiceAuth.isAuthorized(
                enabled = AppConfig.webServiceAuthEnabled,
                expectedToken = AppConfig.webServiceToken,
                parameters = session.parameters,
                headers = session.headers,
            )
        ) return null
        return newFixedLengthResponse(
                Response.Status.UNAUTHORIZED,
                "application/json",
                """{"isSuccess":false,"errorMsg":"Unauthorized: invalid or missing token"}"""
            ).apply {
                addHeader("Access-Control-Allow-Origin", session.headers["origin"] ?: "*")
                addHeader("WWW-Authenticate", "Bearer realm=\"legado\"")
            }
    }

    override fun serve(session: IHTTPSession): Response {
        WebService.serve()
        var returnData: ReturnData? = null
        // 必须保留完整的内容类型（Content-Type）请求头，包括多部分表单的边界参数；重写时若丢失该参数，请求体将无法解析。
        val ct = ContentType(session.headers["content-type"]).tryUTF8()
        session.headers["content-type"] = ct.contentTypeHeader
        var uri = session.uri

        val startAt = System.currentTimeMillis()
        LogUtils.d(TAG) {
            "${session.method.name} - $uri - Start($startAt)"
        }

        try {
            when (session.method) {
                Method.OPTIONS -> {
                    val response = newFixedLengthResponse("")
                    response.addHeader("Access-Control-Allow-Methods", "POST")
                    response.addHeader("Access-Control-Allow-Headers", "content-type,authorization,token")
                    response.addHeader("Access-Control-Allow-Origin", session.headers["origin"])
                    return response
                }

                Method.POST -> {
                    if (isApiRequest(uri)) {
                        val authResponse = checkAuth(session)
                        if (authResponse != null) return authResponse
                    }

                    var postData: String? = null
                    val files = HashMap<String, String>()
                    if (uri == "/addLocalBook") {
                        session.parseBody(files)
                        postData = files["postData"]
                    } else {
                        try {
                            postData = RequestBodyReader.read(
                                session.headers["content-length"], session.inputStream
                            )
                        } catch (e: RequestBodyException) {
                            return newFixedLengthResponse(
                                if (e.tooLarge) Response.Status.PAYLOAD_TOO_LARGE
                                else Response.Status.BAD_REQUEST,
                                "application/json",
                                GSON.toJson(ReturnData().setErrorMsg(e.message ?: "Invalid request body"))
                            ).apply {
                                addHeader("Access-Control-Allow-Origin", session.headers["origin"] ?: "*")
                                addHeader("Connection", "close")
                            }
                        }
                    }

                    returnData = runBlocking {
                        when (uri) {
                            "/saveBookSource" -> BookSourceController.saveSource(postData)
                            "/saveBookSources" -> BookSourceController.saveSources(postData)
                            "/deleteBookSources" -> BookSourceController.deleteSources(postData)
                            "/saveRssSource" -> RssSourceController.saveSource(postData)
                            "/saveRssSources" -> RssSourceController.saveSources(postData)
                            "/deleteRssSources" -> RssSourceController.deleteSources(postData)
                            "/getParagraphReviews" -> ParagraphReviewController.load(postData)
                            "/saveBook" -> BookController.saveBook(postData)
                            "/deleteBook" -> BookController.deleteBook(postData)
                            "/saveBookProgress" -> BookController.saveBookProgress(postData)
                            "/addLocalBook" -> BookController.addLocalBook(session.parameters, files)
                            "/saveReadConfig" -> BookController.saveWebReadConfig(postData)
                            "/saveReviewCardSettings" -> ReviewCardSettingsController.saveReviewCardSettings(postData)
                            "/saveReplaceRule" -> ReplaceRuleController.saveRule(postData)
                            "/deleteReplaceRule" -> ReplaceRuleController.delete(postData)
                            "/testReplaceRule" -> ReplaceRuleController.testRule(postData)
                            else -> null
                        }
                    }
                }

                Method.GET -> {
                    if (isApiRequest(uri)) {
                        val authResponse = checkAuth(session)
                        if (authResponse != null) return authResponse
                    }

                    val parameters = session.parameters

                    when (uri) {
                        //书架页按钮会以 /backup/ 带尾斜杠访问，两种写法都要命中备份接口
                        "/backup", "/backup/" -> {
                            val response = BackupController.backup()
                            response.addHeader("Access-Control-Allow-Origin", session.headers["origin"])
                            LogUtils.d(TAG) {
                                "${session.method.name} - $uri - End($startAt)"
                            }
                            return response
                        }
                    }

                    returnData = when (uri) {
                        "/getBookSource" -> BookSourceController.getSource(parameters)
                        "/getBookSources" -> BookSourceController.sources
                        "/getBookshelf" -> BookController.bookshelf
                        "/getBookshelfGroups" -> BookController.bookshelfGroups
                        "/getChapterList" -> BookController.getChapterList(parameters)
                        "/refreshToc" -> BookController.refreshToc(parameters)
                        "/getBookContent" -> BookController.getBookContent(parameters)
                        "/cover" -> BookController.getCover(parameters)
                        "/image" -> BookController.getImg(parameters)
                        "/getReadConfig" -> BookController.getWebReadConfig()
                        "/getReviewCardSettings" -> ReviewCardSettingsController.getReviewCardSettings()
                        "/getRssSource" -> RssSourceController.getSource(parameters)
                        "/getRssSources" -> RssSourceController.sources
                        "/getReplaceRules" -> ReplaceRuleController.allRules
                        "/backupPreview" -> BackupController.getBackupPreview()
                        else -> null
                    }
                }

                else -> Unit
            }

            if (returnData == null) {
                if (uri.endsWith("/"))
                    uri += "index.html"
                return assetsWeb.getResponse(uri)
            }

            val response = if (returnData.data is io.legado.app.model.WebSvgImage.Response) {
                val svg = (returnData.data as io.legado.app.model.WebSvgImage.Response).svg
                newFixedLengthResponse(Response.Status.OK, "image/svg+xml; charset=utf-8", svg).apply {
                    addHeader("Cache-Control", "no-store")
                    addHeader("X-Content-Type-Options", "nosniff")
                    addHeader("Content-Security-Policy", "default-src 'none'; img-src data:; style-src 'unsafe-inline'; sandbox")
                }
            } else if (returnData.data is Bitmap) {
                val outputStream = ByteArrayOutputStream()
                (returnData.data as Bitmap).compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                val byteArray = outputStream.toByteArray()
                outputStream.close()
                val inputStream = ByteArrayInputStream(byteArray)
                newFixedLengthResponse(
                    Response.Status.OK,
                    "image/png",
                    inputStream,
                    byteArray.size.toLong()
                )
            } else {
                val data = returnData.data
                if (data is List<*> && data.size > ReadConstants.CHUNKED_RESPONSE_LIST_THRESHOLD) {
                    val pipe = Pipe(ReadConstants.PIPE_BUFFER_SIZE.toLong())
                    Coroutine.async {
                        pipe.sink.buffer().outputStream().bufferedWriter(Charsets.UTF_8).use {
                            GSON.toJson(returnData, it)
                        }
                    }
                    newChunkedResponse(
                        Response.Status.OK,
                        "application/json",
                        pipe.source.buffer().inputStream()
                    )
                } else {
                    newFixedLengthResponse(GSON.toJson(returnData))
                }
            }
            response.addHeader("Access-Control-Allow-Methods", "GET, POST")
            response.addHeader("Access-Control-Allow-Origin", session.headers["origin"])
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - End($startAt)"
            }
            return response
        } catch (e: Exception) {
            LogUtils.d(TAG) {
                "${session.method.name} - $uri - Error End($startAt): ${e.javaClass.simpleName}"
            }
            return newFixedLengthResponse("请求处理失败")
        }

    }

    companion object {
        private const val TAG = "HttpServer"
    }

}
