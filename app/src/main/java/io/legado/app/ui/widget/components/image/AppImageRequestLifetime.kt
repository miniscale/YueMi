package io.legado.app.ui.widget.components.image

/** 可观察的请求状态，供 Compose 宿主选择占位、错误或已加载内容。 */
internal enum class AppImageRequestState { LOADING, DISPLAYED, FAILED }

/**
 * 保存 AppDrawablePainter 读取的 Drawable 引用，并按失效原因区分回调。
 * 帧失效只通知绘制观察者；替换或清除资源时通知固有尺寸观察者。
 * 执行分离回调前，先移除已加载资源的引用。
 */
internal class AppImageDrawableSlot<T : Any>(
    private val attach: (T, onInvalidated: () -> Unit) -> (() -> Unit),
    private val detachUnattached: (T) -> Unit,
    private val onFrameInvalidated: () -> Unit,
    private val onResourceChanged: () -> Unit,
) {
    var resource: T? = null
        private set
    var fallback: T? = null
        private set
    val drawable: T? get() = resource ?: fallback

    private var attached: T? = null
    private var detach: (() -> Unit)? = null
    private var generation = 0L
    private var resourceOwner: Any? = null

    fun show(next: T?) {
        if (resource === next && resourceOwner == null) return
        resource = next
        resourceOwner = null
        updateAttachedDrawable()
    }

    /** 将资源槽的唯一所有权交给新请求，并使旧请求的回调失效。 */
    fun claim(owner: Any) {
        if (resourceOwner === owner) return
        resourceOwner = owner
        if (resource != null) {
            resource = null
            updateAttachedDrawable()
        }
    }

    /** 仅当请求仍拥有此资源槽时才发布资源。 */
    fun showOwned(next: T, owner: Any): Boolean {
        if (resourceOwner !== owner) return false
        resource = next
        updateAttachedDrawable()
        return true
    }

    fun clearResource(expected: T? = resource): T? {
        if (expected == null || resource !== expected) return null
        resource = null
        resourceOwner = null
        updateAttachedDrawable()
        return expected
    }

    fun isOwner(owner: Any): Boolean = resourceOwner === owner

    fun releaseOwner(owner: Any) {
        if (resourceOwner === owner) resourceOwner = null
    }

    /** 仅清除当前由该请求令牌拥有的资源。 */
    fun clearOwned(owner: Any, expected: T?): Boolean {
        if (resourceOwner !== owner || expected == null || resource !== expected) return false
        resource = null
        updateAttachedDrawable()
        return true
    }

    fun setFallback(next: T?) {
        if (fallback === next) return
        fallback = next
        updateAttachedDrawable()
    }

    private fun updateAttachedDrawable() {
        val next = drawable
        if (attached === next) return
        val old = attached
        val oldDetach = detach
        attached = null
        detach = null
        generation++
        if (old != null) {
            if (oldDetach != null) oldDetach() else detachUnattached(old)
        }
        attached = next
        if (next != null) {
            val currentGeneration = generation
            detach = attach(next) {
                if (generation == currentGeneration && attached === next) onFrameInvalidated()
            }
        }
        onResourceChanged()
    }
}

/**
 * 实际 Glide CustomTarget 与 JVM 回归测试共用的回调状态。
 * 外部清除请求后，target 仍保持活动状态，因此 Glide 可以再次向同一 target 交付资源。
 */
internal class AppImageRequestLifetime<T : Any>(
    private val slot: AppImageDrawableSlot<T>,
    private val onStateChanged: (AppImageRequestState) -> Unit,
) {
    private var active = true
    private val owner = Any()
    private var ownedResource: T? = null

    init {
        slot.claim(owner)
    }

    fun onResourceReady(resource: T): Boolean {
        if (!active || !slot.showOwned(resource, owner)) return false
        ownedResource = resource
        onStateChanged(AppImageRequestState.DISPLAYED)
        return true
    }

    /** 在将控制权交还给 Glide 前同步分离 Painter。 */
    fun onLoadCleared(onDetached: () -> Unit = {}): Boolean {
        if (!active || !slot.isOwner(owner)) return false
        slot.clearOwned(owner, ownedResource)
        ownedResource = null
        onDetached()
        onStateChanged(AppImageRequestState.LOADING)
        return true
    }

    fun onLoadFailed(): Boolean {
        if (!active || !slot.isOwner(owner)) return false
        slot.clearOwned(owner, ownedResource)
        ownedResource = null
        onStateChanged(AppImageRequestState.FAILED)
        return true
    }

    fun currentResource(): T? = ownedResource.takeIf { active && slot.isOwner(owner) }

    /** 必须先于 RequestManager.clear(target) 调用，因为 clear 可能重入调用 onLoadCleared。 */
    fun close() {
        if (!active) return
        active = false
        slot.clearOwned(owner, ownedResource)
        slot.releaseOwner(owner)
        ownedResource = null
    }
}

/**
 * 供 AppImage 的 CustomTarget 直接使用、与平台无关的回调桥接层。动画或尺寸回调执行前，必须先通过
 * 生命周期校验确认资源归属；迟到的回调不能修改可能已被其他 target 接管的 Drawable。所有回调均在 UI 线程执行。
 */
internal class AppImageTargetCallbacks<T : Any>(
    slot: AppImageDrawableSlot<T>,
    onStateChanged: (AppImageRequestState) -> Unit,
    private val onResourceDisplayed: (T) -> Unit,
) {
    private val lifetime = AppImageRequestLifetime(slot, onStateChanged)

    fun onResourceReady(resource: T): Boolean {
        if (!lifetime.onResourceReady(resource)) return false
        onResourceDisplayed(resource)
        return true
    }

    fun currentResource(): T? = lifetime.currentResource()

    fun onLoadCleared(): Boolean = lifetime.onLoadCleared()

    fun onLoadFailed(): Boolean = lifetime.onLoadFailed()

    fun close() = lifetime.close()
}
