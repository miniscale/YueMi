package io.legado.app.utils

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.provider.DocumentsContractCompat

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * 按文档提供方的约定尝试将 Uri 转为本地路径。
 *
 * 仅覆盖部分主存储、下载和媒体 Uri；返回值不保证是可直接访问的真实文件。
 * 查询回退共用当前 Uri 和缓存文件 tmp，不适合并发调用。
 */
@Suppress("unused")
object RealPathUtil {
    /** 最近一次传给 getPath 的 Uri，供 _data 查询异常时复制内容使用。 */
    private var filePathUri: Uri? = null

    /**
     * 按提供方解析路径；普通 content Uri 查询 _data，Google Photos 返回末段。
     * 未匹配分支返回 uri.path；下载文档要求 ID 能转为 Long，不满足时会抛出异常。
     * _data 查询抛出 IllegalArgumentException 时，尝试覆盖缓存文件 tmp 并返回其路径。
     */
    fun getPath(context: Context, uri: Uri): String? {
        // Android 4.4 起按 DocumentsContract 文档 Uri 处理。
        @SuppressLint("ObsoleteSdkInt")
        val isKitKat = Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT
        filePathUri = uri
        // 文档提供方
        if (isKitKat && DocumentsContract.isDocumentUri(context, uri)) { // 外部存储文档提供方
            if (isExternalStorageDocument(uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                val split = docId.split(":")
                val type = split[0]
                if ("primary".equals(type, ignoreCase = true)) {
                    return Environment.getExternalStorageDirectory().toString() + "/" + split[1]
                }
            } else if (isDownloadsDocument(uri)) {
                val id = DocumentsContract.getDocumentId(uri)
                val contentUri = ContentUris.withAppendedId(
                    Uri.parse("content://downloads/public_downloads"),
                    java.lang.Long.valueOf(id)
                )
                //return getDataColumn(context, uri, null, null);
                return getDataColumn(context, contentUri, null, null)
            } else if (isMediaDocument(uri)) {
                val docId = DocumentsContract.getDocumentId(uri)
                val split = docId.split(":").toTypedArray()
                val type = split[0]
                var contentUri: Uri? = null
                when (type) {
                    "image" -> {
                        contentUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }

                    "video" -> {
                        contentUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    }

                    "audio" -> {
                        contentUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    }
                }
                val selection = "_id=?"
                val selectionArgs = arrayOf(split[1])
                return getDataColumn(context, contentUri, selection, selectionArgs)
            }
        } else if (DocumentsContractCompat.isTreeUri(uri)) {
            if (isExternalStorageDocument(uri)) {
                val docId = DocumentsContract.getTreeDocumentId(uri)
                val split = docId.split(":")
                val type = split[0]
                if ("primary".equals(type, ignoreCase = true)) {
                    return Environment.getExternalStorageDirectory().toString() + "/" + split[1]
                }
            }
        } else if ("content".equals(uri.scheme, ignoreCase = true)) { // 普通 content Uri 按提供方读取末段或查询 _data。
            return if (isGooglePhotosUri(uri)) uri.lastPathSegment
            else getDataColumn(context, uri, null, null)
        } else if ("file".equals(uri.scheme, ignoreCase = true)) {
            return uri.path
        }
        return uri.path
    }

    /** 仅将外部存储提供方 primary 卷的树 Uri 转为路径；其他情况返回 null。 */
    fun getTreePath(uri: Uri): String? {
        if (!DocumentsContractCompat.isTreeUri(uri) || !isExternalStorageDocument(uri)) {
            return null
        }
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val split = docId.split(":")
        if (split.size < 2) {
            return null
        }
        val type = split[0]
        if ("primary".equals(type, ignoreCase = true)) {
            return Environment.getExternalStorageDirectory().toString() + "/" + split[1]
        }
        return null
    }

    /**
     * 查询首行的 _data 列；查询参数或列无效时，尝试复制最近一次 getPath 的 Uri 到缓存。
     *
     * @param context 用于查询和打开文件描述符的上下文
     * @param uri 要查询的 Uri
     * @param selection 可选的查询条件
     * @param selectionArgs 可选的查询条件参数
     * @return _data 值、回退复制后的缓存路径，或无结果时的 null
     */
    private fun getDataColumn(
        context: Context, uri: Uri?, selection: String?,
        selectionArgs: Array<String>?
    ): String? {
        var cursor: Cursor? = null
        val column = "_data"
        val projection = arrayOf(
            column
        )
        try {
            cursor =
                context.contentResolver.query(uri!!, projection, selection, selectionArgs, null)
            if (cursor != null && cursor.moveToFirst()) {
                val index = cursor.getColumnIndexOrThrow(column)
                return cursor.getString(index)
            }
        } catch (e: IllegalArgumentException) {
            e.printOnDebug()
            val file = File(context.cacheDir, "tmp")
            val filePath = file.absolutePath
            try {
                return context.contentResolver.openFileDescriptor(filePathUri!!, "r")?.use {
                    val fd = it.fileDescriptor
                    FileInputStream(fd).use { fis ->
                        FileOutputStream(filePath).use { fos ->
                            fis.copyTo(fos)
                        }
                    }
                    File(filePath).absolutePath
                }
            } catch (e: IOException) {
                e.printStackTrace()
            }
        } finally {
            cursor?.close()
        }
        return null
    }

    /**
     * @param uri 待检查的 Uri
     * @return authority 是否为 ExternalStorageProvider
     */
    private fun isExternalStorageDocument(uri: Uri): Boolean {
        return "com.android.externalstorage.documents" == uri.authority
    }

    /**
     * @param uri 待检查的 Uri
     * @return authority 是否为 DownloadsProvider
     */
    private fun isDownloadsDocument(uri: Uri): Boolean {
        return "com.android.providers.downloads.documents" == uri.authority
    }

    /**
     * @param uri 待检查的 Uri
     * @return authority 是否为 MediaProvider
     */
    private fun isMediaDocument(uri: Uri): Boolean {
        return "com.android.providers.media.documents" == uri.authority
    }

    /**
     * @param uri 待检查的 Uri
     * @return authority 是否为 Google Photos
     */
    private fun isGooglePhotosUri(uri: Uri): Boolean {
        return "com.google.android.apps.photos.content" == uri.authority
    }
}