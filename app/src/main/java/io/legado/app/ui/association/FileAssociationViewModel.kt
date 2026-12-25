package io.legado.app.ui.association

import android.app.Application
import android.net.Uri
import androidx.lifecycle.MutableLiveData
import io.legado.app.R
import io.legado.app.constant.AppLog
import io.legado.app.constant.AppPattern
import io.legado.app.constant.AppPattern.bookFileRegex
import io.legado.app.data.entities.Book
import io.legado.app.model.localBook.LocalBook
import io.legado.app.utils.*
import io.legado.app.utils.compress.ZipUtils
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

class FileAssociationViewModel(application: Application) : BaseAssociationViewModel(application) {
    val importBookLiveData = MutableLiveData<Uri>()
    val importRedThemeLiveData = MutableLiveData<Uri>()
    val onLineImportLive = MutableLiveData<Uri>()
    val openBookLiveData = MutableLiveData<Book>()
    val notSupportedLiveData = MutableLiveData<Pair<Uri, String>>()
    private var sharedTextDispatched = false
    @Volatile private var sharedImportFile: File? = null

    fun dispatchIntent(uri: Uri) {
        executeLazy {
            //如果是普通的url，需要根据返回的内容判断是什么
            if (uri.isContentScheme() || uri.isFileScheme()) {
                val fileDoc = FileDoc.fromUri(uri, false)
                val fileName = fileDoc.name
                // .red 文件：Reeden 阅读 App 的主题包格式（RED 头 + ZIP 数据）
                if (fileName.endsWith(".red", ignoreCase = true)) {
                    importRedThemeLiveData.postValue(fileDoc.uri)
                    return@executeLazy
                }
                if (fileName.matches(AppPattern.archiveFileRegex)) {
                    // .zip 文件：检查是否为主题包
                    if (fileName.endsWith(".zip", ignoreCase = true) && isThemeZip(fileDoc)) {
                        importRedThemeLiveData.postValue(fileDoc.uri)
                        return@executeLazy
                    }
                    ArchiveUtils.deCompress(fileDoc, ArchiveUtils.TEMP_PATH) {
                        it.matches(bookFileRegex) || it.endsWith(".red", ignoreCase = true)
                    }.ifEmpty {
                        errorLive.postValue(context.getString(R.string.wrong_format))
                        return@executeLazy
                    }.forEach {
                        dispatch(FileDoc.fromFile(it))
                    }
                } else {
                    dispatch(fileDoc)
                }
            } else {
                onLineImportLive.postValue(uri)
            }
        }.onError {
            it.printOnDebug()
            val msg = "无法打开文件\n${it.localizedMessage}"
            errorLive.postValue(msg)
            AppLog.put(msg, it, dialogName = "文件关联")
        }.start()
    }

    private fun dispatch(fileDoc: FileDoc) {
        val input = fileDoc.openInputStream().getOrThrow()
        kotlin.runCatching {
            if (input.isJson()) {
                importJson(fileDoc.uri)
                return
            }
        }.onFailure {
            it.printOnDebug()
            AppLog.put("尝试导入为JSON文件失败\n${it.localizedMessage}", it, dialogName = "文件关联")
        }
        if (fileDoc.name.endsWith(".js", ignoreCase = true)) {
            // 解析单文件书源会运行脚本，外部文件须先经用户确认。
            successLive.postValue("jsBookSource" to fileDoc.uri.toString())
            return
        }
        if (fileDoc.name.endsWith(".red", ignoreCase = true)) {
            importRedThemeLiveData.postValue(fileDoc.uri)
            return
        }
        if (fileDoc.name.matches(bookFileRegex)) {
            importBookLiveData.postValue(fileDoc.uri)
            return
        }
        notSupportedLiveData.postValue(Pair(fileDoc.uri, fileDoc.name))
    }

    /**
     * 检测 zip 文件是否包含主题包清单文件。
     *
     * 兼容四种主题包格式：
     * - 当前分支：application_theme.json
     * - archive_primate_beta 分支：appearance_kit.json
     * - MD3-main 分支：manifest.json
     * - Reeden 阅读 App：theme.json
     */
    private fun isThemeZip(fileDoc: FileDoc): Boolean {
        return kotlin.runCatching {
            fileDoc.openInputStream().getOrThrow().use { input ->
                ZipUtils.getFilesName(input) { true }.any { name ->
                    val normalized = name.replace('\\', '/').trim('/')
                    normalized.endsWith("application_theme.json", ignoreCase = true) ||
                        normalized.equals("application_theme.json", ignoreCase = true) ||
                        normalized.endsWith("appearance_kit.json", ignoreCase = true) ||
                        normalized.equals("appearance_kit.json", ignoreCase = true) ||
                        normalized.endsWith("manifest.json", ignoreCase = true) ||
                        normalized.equals("manifest.json", ignoreCase = true) ||
                        normalized.endsWith("theme.json", ignoreCase = true) ||
                        normalized.equals("theme.json", ignoreCase = true)
                }
            }
        }.getOrDefault(false)
    }

    fun importBook(uri: Uri) {
        val book = LocalBook.importFile(uri)
        openBookLiveData.postValue(book)
    }

    /** 链接走在线类型识别；规则正文只向弹窗传递私有缓存 URI，避免大文本跨组件传递。 */
    fun dispatchSharedText(text: String) {
        if (sharedTextDispatched) return
        sharedTextDispatched = true
        executeLazy {
            val content = text.trim().removePrefix("\uFEFF")
            if (content.isJson()) {
                val file = File.createTempFile("shared_import_", ".json", context.cacheDir)
                sharedImportFile = file
                file.writeText(content)
                importJson(Uri.fromFile(file))
            } else {
                val url = extractSharedImportUrl(content) ?: run {
                    errorLive.postValue(context.getString(R.string.wrong_format))
                    return@executeLazy
                }
                onLineImportLive.postValue(
                    Uri.Builder()
                        .scheme("legado")
                        .authority("import")
                        .appendPath("auto")
                        .appendQueryParameter("src", url)
                        .build()
                )
            }
        }.onError {
            it.printOnDebug()
            errorLive.postValue(context.getString(R.string.wrong_format))
        }.start()
    }

    /** 分享参数错误时复用文件关联页的错误提示和退出流程。 */
    fun reportInvalidSharedContent() {
        errorLive.value = context.getString(R.string.wrong_format)
    }

    override fun onCleared() {
        sharedImportFile?.delete()
        super.onCleared()
    }
}

private val sharedImportUrlRegex =
    Regex("""(?<!["'])https?://[^\s"'<>，。；、]+""", RegexOption.IGNORE_CASE)

private val sharedImportUrlTrailingPunctuation = setOf(
    '.', ',', ';', ':', '!', '?',
    '\u3002', '\uff0c', '\uff1b', '\uff1a', '\uff01', '\uff1f', '\u3001'
)

private val sharedImportUrlBrackets = listOf(
    '(' to ')', '[' to ']', '{' to '}',
    '\uff08' to '\uff09', '\u3010' to '\u3011', '\u300a' to '\u300b'
)

/**
 * 从分享文本中提取唯一可导入的 http(s) 链接。
 *
 * 多个链接、JSON 文本（规则本身通常内嵌链接）或无法解析的地址都返回 null。
 */
internal fun extractSharedImportUrl(text: String): String? {
    if (text.isJson()) return null
    val match = sharedImportUrlRegex.findAll(text).singleOrNull() ?: return null
    // 链接会编码为另一个 Activity 的查询参数，需给 Binder 留出编码空间。
    if (match.value.length > 32_000) return null
    return match.value.trimSharedImportUrlSuffix().takeIf { it.toHttpUrlOrNull() != null }
}

private fun String.trimSharedImportUrlSuffix(): String {
    // 一次统计多余的闭括号，保留路径内配对括号，避免长串括号反复扫描。
    val extra = sharedImportUrlBrackets.associate { (open, close) ->
        close to (count { it == close } - count { it == open })
    }.toMutableMap()
    return trimEnd { ch ->
        val remaining = extra[ch] ?: 0
        if (remaining > 0) extra[ch] = remaining - 1
        remaining > 0 || ch in sharedImportUrlTrailingPunctuation
    }
}
