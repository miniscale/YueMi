package io.legado.app.help.glide

import com.bumptech.glide.load.Option
import com.bumptech.glide.load.Options
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.BookSource
import java.io.InputStream

object OkHttpModelLoader : ModelLoader<GlideUrl?, InputStream?> {

    val loadOnlyWifiOption = Option.memory("loadOnlyWifi", false)
    val sourceOriginOption = Option.memory<String>("sourceOrigin")
    val mangaOption = Option.memory<Boolean>("manga",false)
    /** 构建请求时捕获书籍，后台加载不再依赖可能已经切换的 ReadManga。 */
    internal val mangaBookOption = Option.memory<Book>("mangaBook")
    internal val mangaSourceOption = Option.memory<BookSource>("mangaSource")
    internal val mangaForceReloadOption = Option.memory("mangaForceReload", false)

    override fun buildLoadData(
        model: GlideUrl,
        width: Int,
        height: Int,
        options: Options,
    ): ModelLoader.LoadData<InputStream?> {
        return ModelLoader.LoadData(model, OkHttpStreamFetcher(model, options))
    }

    override fun handles(model: GlideUrl): Boolean {
        return true
    }

}
