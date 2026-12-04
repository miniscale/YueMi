package io.legado.app.help.glide

import com.bumptech.glide.Priority
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.data.DataFetcher
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import com.bumptech.glide.signature.ObjectKey
import io.legado.app.exception.NoStackTraceException
import io.legado.app.model.ReadManga
import io.legado.app.model.analyzeRule.AnalyzeUrl
import io.legado.app.utils.ImageUtils
import com.script.rhino.runScriptWithContext
import kotlinx.coroutines.Job
import java.io.InputStream

/** 将漫画 data: 地址交给书源规则解析和图片解密，再向 Glide 提供输入流。 */
class LegadoDataUrlLoader : ModelLoader<String, InputStream> {

    /** 仅在未显式关闭漫画选项时建立请求，以原始地址作为缓存键。 */
    override fun buildLoadData(
        model: String,
        width: Int,
        height: Int,
        options: Options
    ): ModelLoader.LoadData<InputStream>? {
        if (options.get(OkHttpModelLoader.mangaOption) == false) {
            return null
        }
        return ModelLoader.LoadData(ObjectKey(model), LegadoDataUrlFetcher(model))
    }

    override fun handles(model: String): Boolean {
        return model.startsWith("data:")
    }

    /** 持有独立取消任务，使用当前漫画书源获取字节并执行图片解密规则。 */
    class LegadoDataUrlFetcher(private val model: String) : DataFetcher<InputStream> {

        private val coroutineContext = Job()

        /** 返回解密后的流；规则解码为空或执行失败时通过失败回调报告。 */
        override fun loadData(
            priority: Priority,
            callback: DataFetcher.DataCallback<in InputStream>
        ) {
            try {
                val bytes = AnalyzeUrl(
                    model, source = ReadManga.bookSource,
                    coroutineContext = coroutineContext
                ).getByteArray()
                val decoded = runScriptWithContext(coroutineContext) {
                    ImageUtils.decode(
                        model, bytes, isCover = false, ReadManga.bookSource, ReadManga.book
                    )?.inputStream()
                }
                if (decoded == null) {
                    throw NoStackTraceException("漫画图片解密失败")
                }
                callback.onDataReady(decoded)
            } catch (e: Exception) {
                callback.onLoadFailed(e)
            }
        }

        override fun cleanup() {
            // 当前未附加清理逻辑
        }

        override fun cancel() {
            coroutineContext.cancel()
        }

        override fun getDataClass(): Class<InputStream> {
            return InputStream::class.java
        }

        override fun getDataSource(): DataSource {
            return DataSource.LOCAL
        }

    }

    /** 为字符串模型创建漫画 data: 地址加载器。 */
    class Factory : ModelLoaderFactory<String, InputStream> {
        override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<String, InputStream> {
            return LegadoDataUrlLoader()
        }

        override fun teardown() {
            // 当前未附加清理逻辑
        }
    }

}
