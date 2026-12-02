package io.legado.app.service

/** 下载服务与管理界面共用的字节进度计算。 */
internal object DownloadProgress {

    /** 保留旧 Int 调用签名，确保现有调用方继续按字节数计算。 */
    fun calculate(downloaded: Int, total: Int): Int =
        calculate(downloaded.toLong(), total.toLong())

    /** 常规字节数使用 Long 乘除，极值回退 BigInteger，避免乘以 100 溢出。 */
    fun calculate(downloaded: Long, total: Long): Int {
        if (total <= 0L || downloaded <= 0L) return 0
        if (downloaded >= total) return 100

        if (downloaded <= Long.MAX_VALUE / 100) {
            return (downloaded * 100 / total).toInt().coerceIn(0, 100)
        }
        return (java.math.BigInteger.valueOf(downloaded)
            .multiply(java.math.BigInteger.valueOf(100))
            .divide(java.math.BigInteger.valueOf(total))
            .toInt())
            .coerceIn(0, 100)
    }
}
