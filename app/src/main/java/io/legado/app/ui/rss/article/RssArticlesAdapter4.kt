package io.legado.app.ui.rss.article

import android.content.Context
import android.view.ViewGroup
import io.legado.app.R
import io.legado.app.base.adapter.ItemViewHolder
import io.legado.app.data.entities.RssArticle
import io.legado.app.databinding.ItemRssArticle4Binding

class RssArticlesAdapter4(context: Context, callBack: CallBack) :
    BaseRssArticlesAdapter<ItemRssArticle4Binding>(context, callBack) {

    override fun getViewBinding(parent: ViewGroup): ItemRssArticle4Binding {
        return ItemRssArticle4Binding.inflate(inflater, parent, false)
    }

    override fun convert(
        holder: ItemViewHolder,
        binding: ItemRssArticle4Binding,
        item: RssArticle,
        payloads: MutableList<Any>
    ) {
        bindArticle(item, payloads, binding.tvTitle, binding.tvPubDate, binding.imageView,
            R.drawable.transparent_placeholder)
    }
}
