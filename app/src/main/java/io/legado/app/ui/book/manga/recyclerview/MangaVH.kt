package io.legado.app.ui.book.manga.recyclerview

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import androidx.viewbinding.ViewBinding
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import io.legado.app.help.glide.progress.ProgressManager
import io.legado.app.model.BookCover
import io.legado.app.ui.book.manga.MangaImageSession
import io.legado.app.ui.book.manga.MangaRatios
import io.legado.app.utils.printOnDebug
import io.legado.app.utils.runOnUI

open class MangaVH<VB : ViewBinding>(val binding: VB, private val context: Context) :
    RecyclerView.ViewHolder(binding.root) {

    internal var ratios = MangaRatios()
    private var activeRequest: Any? = null

    protected lateinit var mLoading: ProgressBar
    protected lateinit var mImage: AppCompatImageView
    protected lateinit var mProgress: TextView
    protected lateinit var mFlProgress: FrameLayout
    protected var mRetry: Button? = null

    fun initComponent(
        loading: ProgressBar,
        image: AppCompatImageView,
        progress: TextView,
        button: Button? = null,
        flProgress: FrameLayout,
    ) {
        mLoading = loading
        mImage = image
        mRetry = button
        mProgress = progress
        mFlProgress = flProgress
    }

    @SuppressLint("CheckResult")
    internal fun loadImageWithRetry(
        imageUrl: String,
        isHorizontal: Boolean,
        transformation: Transformation<Bitmap>?,
        session: MangaImageSession,
        forceReload: Boolean = false,
    ) {
        releaseImage()
        if (context is Activity && (context.isDestroyed || context.isFinishing)) return
        val request = Any()
        activeRequest = request
        mImage.tag = imageUrl
        mFlProgress.isVisible = true
        mLoading.isVisible = true
        mRetry?.isGone = true
        mProgress.isVisible = true
        ProgressManager.addListener(imageUrl) { _, percentage, _, _ ->
            runOnUI {
                if (activeRequest === request) {
                    @SuppressLint("SetTextI18n")
                    mProgress.text = "$percentage%"
                }
            }
        }
        try {
            applyImageLayout(session.ratioKey, imageUrl, isHorizontal)
            // 下载、解密与共享缓存均由 fetcher 完成，ViewHolder 只管理 Glide 目标。
            loadImageFromUri(imageUrl, isHorizontal, transformation, session, request, forceReload)
        } catch (e: Exception) {
            e.printOnDebug()
            showLoadFailure(request, imageUrl)
        }
    }

    /** 先失效回调，再取消目标请求，防止同 URL 的旧请求更新复用后的页面。 */
    internal fun releaseImage() {
        activeRequest = null
        (mImage.tag as? String)?.let(ProgressManager::removeListener)
        mImage.tag = null
        // 回收时 Activity 可能已经销毁，只清理目标 View 的请求。
        Glide.with(context.applicationContext).clear(mImage)
    }

    private fun showLoadFailure(request: Any, uri: String) {
        if (activeRequest !== request) return
        ProgressManager.removeListener(uri)
        mFlProgress.isVisible = true
        mLoading.isGone = true
        mRetry?.isVisible = true
        mProgress.isGone = true
    }

    private fun applyImageLayout(ratioKey: String, url: String, isHorizontal: Boolean) {
        if (isHorizontal) {
            itemView.updateLayoutParams<ViewGroup.LayoutParams> {
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
        } else {
            applyPageHeight(ratioKey, url)
        }
        itemView.minimumHeight = 0
        mImage.updateLayoutParams<FrameLayout.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
            gravity = if (isHorizontal) Gravity.CENTER else Gravity.NO_GRAVITY
        }
        mImage.scaleType = if (isHorizontal) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.FIT_XY
    }

    private fun applyPageHeight(ratioKey: String, url: String) {
        val ratio = ratios.get(ratioKey, url) ?: ratios.bookRatio(ratioKey)
        val pageWidth = (itemView.parent as? ViewGroup)?.let {
            it.width - it.paddingLeft - it.paddingRight
        }?.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val height = (pageWidth * ratio).toInt().coerceAtLeast(1)
        if (itemView.layoutParams.height != height) {
            itemView.updateLayoutParams<ViewGroup.LayoutParams> { this.height = height }
        }
        itemView.minimumHeight = 0
    }

    // 统一的 Glide 图片加载入口，支持文件路径和网络 URL 两种来源
    @SuppressLint("CheckResult")
    private fun loadImageFromUri(
        uri: String,
        isHorizontal: Boolean,
        transformation: Transformation<Bitmap>?,
        session: MangaImageSession,
        request: Any,
        forceReload: Boolean,
    ) {
        BookCover.loadManga(
            context,
            uri,
            sourceOrigin = session.book?.origin,
            transformation = transformation,
            book = session.book,
            bookSource = session.source,
            forceReload = forceReload,
        ).addListener(object : RequestListener<Drawable> {
            override fun onLoadFailed(
                e: GlideException?,
                model: Any?,
                target: Target<Drawable>,
                isFirstResource: Boolean,
            ): Boolean {
                if (activeRequest !== request) return true
                showLoadFailure(request, uri)
                return false
            }

            override fun onResourceReady(
                resource: Drawable,
                model: Any,
                target: Target<Drawable>?,
                dataSource: DataSource,
                isFirstResource: Boolean,
            ): Boolean {
                if (activeRequest !== request) return true
                ProgressManager.removeListener(uri)
                mFlProgress.isGone = true
                ratios.put(session.ratioKey, uri, resource.intrinsicWidth, resource.intrinsicHeight)
                applyImageLayout(session.ratioKey, uri, isHorizontal)
                return false
            }
        }).into(mImage)
    }
}
