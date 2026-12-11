package io.legado.app.web.mcp

import fi.iki.elonen.NanoHTTPD
import io.legado.app.service.McpService
import io.legado.app.help.config.AppConfig
import io.legado.app.web.WebServiceAuth
import io.legado.app.web.RequestBodyReader
import io.legado.app.web.RequestBodyException

/** 独立 MCP 端口复用 Web 认证；必须先认证，再读取有界 JSON 请求体。 */
class McpHttpServer internal constructor(
    port: Int,
    private val authentication: () -> Pair<Boolean, String>,
    private val handler: (Method, String, String?, McpExecution.Session) -> Response,
    private val onRequest: () -> Unit
) : NanoHTTPD(port) {
    private val execution = McpExecution.Session()

    constructor(port: Int) : this(
        port,
        { AppConfig.webServiceAuthEnabled to AppConfig.webServiceToken },
        McpServer::serve,
        { McpService.serve() }
    ) {
        AppConfig.initializeWebServiceAuth()
    }

    override fun serve(session: IHTTPSession): Response {
        onRequest()
        val (enabled, token) = authentication()
        return dispatch(session, enabled, token) { method, uri, body ->
            handler(method, uri, body, execution)
        }
    }

    override fun stop() {
        execution.close()
        super.stop()
    }

    companion object {
        private val bodyPermits = java.util.concurrent.Semaphore(4)
        /** 独立于 Android 配置的请求边界，便于验证拒绝路径不会读取请求体。 */
        internal fun dispatch(
            session: IHTTPSession,
            authEnabled: Boolean,
            token: String,
            handler: (Method, String, String?) -> Response
        ): Response {
            if (!WebServiceAuth.isAuthorized(authEnabled, token, session.parameters, session.headers)) {
                return newFixedLengthResponse(Response.Status.UNAUTHORIZED, MIME_PLAINTEXT, "Unauthorized")
            }
            if (!bodyPermits.tryAcquire()) {
                return newFixedLengthResponse(Response.Status.SERVICE_UNAVAILABLE, MIME_PLAINTEXT, "MCP server is busy")
            }
            return try {
                val body = if (session.method == Method.POST) {
                    RequestBodyReader.read(session.headers["content-length"], session.inputStream)
                } else null
                handler(session.method, session.uri, body)
            } catch (e: RequestBodyException) {
                newFixedLengthResponse(
                    if (e.tooLarge) Response.Status.PAYLOAD_TOO_LARGE else Response.Status.BAD_REQUEST,
                    MIME_PLAINTEXT, e.message
                )
            } catch (e: java.io.IOException) {
                newFixedLengthResponse(Response.Status.BAD_REQUEST, MIME_PLAINTEXT, "Cannot read request body")
            } finally {
                bodyPermits.release()
            }
        }
    }
}
