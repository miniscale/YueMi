package io.legado.app.help.glide

import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.load.model.ModelLoader
import com.bumptech.glide.load.model.ModelLoaderFactory
import com.bumptech.glide.load.model.MultiModelLoaderFactory
import okhttp3.Call
import java.io.InputStream


/** 为 Glide 提供共享的 [OkHttpModelLoader]，工厂本身不持有 HTTP 客户端。 */
object OkHttpModeLoaderFactory: ModelLoaderFactory<GlideUrl?, InputStream?> {

    override fun build(multiFactory: MultiModelLoaderFactory): ModelLoader<GlideUrl?, InputStream?> {
        return OkHttpModelLoader
    }

    override fun teardown() {
        // 工厂不持有客户端，当前未附加清理逻辑
    }

}