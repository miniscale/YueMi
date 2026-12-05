package io.legado.app.ui.book.cacheSelector

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import io.legado.app.data.appDb
import io.legado.app.data.repository.BookCacheGroupRepository
import splitties.init.appCtx

/** 在页面装配入口注入分组依赖，ViewModel 本身只依赖 Gateway 契约。 */
internal object BookCacheSelectorViewModelFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(BookCacheSelectorViewModel::class.java))
        return BookCacheSelectorViewModel(
            appCtx as Application,
            BookCacheGroupRepository(appDb.bookGroupDao)
        ) as T
    }
}
