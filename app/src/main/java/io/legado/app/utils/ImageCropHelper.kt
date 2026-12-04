package io.legado.app.utils

import android.content.Context
import android.net.Uri
import io.legado.app.ui.image.ImageCropContract
import java.io.File
import kotlin.math.abs

/**
 * 图片裁剪辅助工具。
 *
 * 封装裁剪请求的构建逻辑，包括宽高比约简、输出路径生成。
 * 宽高比分量先取绝对值并至少设为 1，再通过 GCD 约简为最简整数比。
 */
object ImageCropHelper {

    /** 裁剪请求：包含请求码、输出路径和裁剪参数 */
    data class Request(
        val requestCode: Int,
        val outputPath: String,
        val params: ImageCropContract.Params
    )

    /**
     * 构建裁剪请求。
     * 宽高比分量归一化后约简，输出路径位于应用外部文件目录的 [dirName] 子目录。
     * 文件名为 prefix_毫秒时间戳.jpg；同毫秒同前缀的调用可能得到相同路径，且此处不创建图片。
     *
     * @param sourceUri 待裁剪图片的 Uri
     * @param requestCode 随请求返回的请求码
     * @param aspectWidth 宽高比的宽分量；取绝对值后至少为 1（Int.MIN_VALUE 最终也为 1）
     * @param aspectHeight 宽高比的高分量，处理方式同 [aspectWidth]
     * @param dirName 外部文件目录下的输出子目录名
     * @param prefix 输出文件名前缀
     * @param targetWidth 原样传给裁剪页面的目标宽度，此处不校验
     * @return 包含输出路径及裁剪参数的请求
     */
    fun buildRequest(
        context: Context,
        sourceUri: Uri,
        requestCode: Int,
        aspectWidth: Int,
        aspectHeight: Int,
        dirName: String,
        prefix: String,
        targetWidth: Int
    ): Request {
        val aspect = normalizeAspect(aspectWidth, aspectHeight)
        val outputPath = createOutputPath(context, dirName, prefix)
        return Request(
            requestCode = requestCode,
            outputPath = outputPath,
            params = ImageCropContract.Params(
                uri = sourceUri,
                aspectWidth = aspect.first,
                aspectHeight = aspect.second,
                dirName = dirName,
                prefix = prefix,
                targetWidth = targetWidth,
                outputPath = outputPath
            )
        )
    }

    private fun createOutputPath(context: Context, dirName: String, prefix: String): String {
        val dir = context.externalFiles.getFile(dirName).apply { mkdirs() }
        return File(dir, "${prefix}_${System.currentTimeMillis()}.jpg").absolutePath
    }

    private fun normalizeAspect(width: Int, height: Int): Pair<Int, Int> {
        val safeWidth = abs(width).coerceAtLeast(1)
        val safeHeight = abs(height).coerceAtLeast(1)
        val divisor = gcd(safeWidth, safeHeight)
        return safeWidth / divisor to safeHeight / divisor
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
