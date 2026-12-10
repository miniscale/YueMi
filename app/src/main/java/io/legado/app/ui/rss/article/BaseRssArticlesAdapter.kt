package io.legado.app.ui.rss.article

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.TextView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.request.target.Target
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.base.adapter.RecyclerAdapter
import io.legado.app.data.entities.RssArticle
import io.legado.app.help.glide.ImageLoader
import io.legado.app.help.glide.OkHttpModelLoader
import io.legado.app.utils.getCompatColor
import io.legado.app.utils.gone
import io.legado.app.utils.visible

/** RSS 列表公共绑定入口，具体样式保留自己的布局与占位资源。 */
abstract class BaseRssArticlesAdapter<VB : ViewBinding>(context: Context, val callBack: CallBack) :
    RecyclerAdapter<RssArticle, VB>(context) {
    private val articleBinder = RssArticleBinder(context)

    protected fun bindArticle(
        item: RssArticle, payloads: List<Any>, title: TextView, pubDate: TextView,
        image: ImageView, gridPlaceholder: Int,
    ) {
        articleBinder.bind(item, payloads, title, pubDate, image, callBack.isGridLayout, gridPlaceholder)
    }

    override fun registerListener(holder: ItemViewHolder, binding: VB) {
        holder.itemView.setOnClickListener {
            getItem(holder.layoutPosition)?.let { callBack.readRss(it) }
        }
    }

    interface CallBack {
        val isGridLayout: Boolean
        fun readRss(rssArticle: RssArticle)
    }
}

/** 保持局部更新不重新加载图片；列表图片由加载结果决定显隐。 */
internal class RssArticleBinder(private val context: Context) {
    @SuppressLint("CheckResult")
    fun bind(
        item: RssArticle, payloads: List<Any>, title: TextView, pubDate: TextView,
        image: ImageView, isGridLayout: Boolean, gridPlaceholder: Int,
    ) {
        if (payloads.isNotEmpty()) {
            payloads.forEach { payload ->
                when (payload) {
                    "read" -> bindRead(title, item.read)
                    "title" -> title.text = item.title
                }
            }
            return
        }
        title.text = item.title
        bindRead(title, item.read)
        pubDate.text = item.pubDate
        if (item.image.isNullOrBlank() && !isGridLayout) {
            image.gone()
        } else {
            val options = RequestOptions().set(OkHttpModelLoader.sourceOriginOption, item.origin)
            ImageLoader.load(context, item.image).apply(options).apply {
                if (isGridLayout) {
                    placeholder(gridPlaceholder)
                } else {
                    addListener(object : RequestListener<Drawable> {
                        override fun onLoadFailed(
                            e: GlideException?, model: Any?, target: Target<Drawable>,
                            isFirstResource: Boolean,
                        ): Boolean {
                            image.gone()
                            return false
                        }

                        override fun onResourceReady(
                            resource: Drawable, model: Any, target: Target<Drawable>?,
                            dataSource: DataSource, isFirstResource: Boolean,
                        ): Boolean {
                            image.visible()
                            return false
                        }
                    })
                }
            }.into(image)
        }
    }

    private fun bindRead(title: TextView, read: Boolean) {
        title.setTextColor(context.getCompatColor(if (read) R.color.tv_text_summary else R.color.primaryText))
    }
}
