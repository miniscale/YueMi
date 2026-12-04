package io.legado.app.help.exoplayer

import android.annotation.SuppressLint
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import kotlin.math.min


/**
 * 将调用方提供的输入流适配为本地媒体数据源，按 DataSpec 的长度限制读取。
 * 输入流在首次使用时创建并复用，关闭后不会自动重新调用 supplier。
 */
@SuppressLint("UnsafeOptInUsageError")
class InputStreamDataSource(private val supplier: () -> InputStream) : BaseDataSource(false) {
    private var dataSpec: DataSpec? = null
    private var bytesRemaining: Long = 0
    private var opened = false
    private val inputStream by lazy {
        supplier.invoke()
    }

    /** 对输入流执行一次位置跳过并开始传输，返回请求长度；未知长度保留为 LENGTH_UNSET。 */
    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        transferInitializing(dataSpec)

        inputStream.skip(dataSpec.position)

        bytesRemaining = dataSpec.length

        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun getUri(): Uri? = dataSpec?.uri

    /** 最多读取请求范围内的剩余字节；已知长度尚未读满就到达流末尾时抛出 EOFException。 */
    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, readLength: Int): Int {
        if (readLength == 0) {
            return 0
        } else if (bytesRemaining == 0L) {
            return C.RESULT_END_OF_INPUT
        }

        val bytesToRead =
            if (bytesRemaining == C.LENGTH_UNSET.toLong()) readLength
            else min(bytesRemaining, readLength.toLong()).toInt()

        val bytesRead = inputStream.read(buffer, offset, bytesToRead)

        if (bytesRead == -1) {
            if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                // 请求指定的字节尚未读满，输入流就已结束
                throw EOFException()
            }
            return C.RESULT_END_OF_INPUT
        }

        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= bytesRead.toLong()
            bytesTransferred(bytesRead)
        }

        return bytesRead
    }

    /** 已打开时关闭输入流，并在关闭抛出异常时仍通知传输结束。 */
    @Throws(IOException::class)
    override fun close() {
        if (!opened) {
            return
        }
        try {
            inputStream.close()
        } finally {
            opened = false
            transferEnded()
        }
    }
}
