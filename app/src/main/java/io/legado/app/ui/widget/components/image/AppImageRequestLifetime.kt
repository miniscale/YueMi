package io.legado.app.ui.widget.components.image

/** Observable request state used by the Compose owner to select placeholder/error/loaded content. */
internal enum class AppImageRequestState { LOADING, DISPLAYED, FAILED }

/**
 * Drawable references read by AppDrawablePainter, with callbacks split by invalidation purpose.
 * Frame invalidation only reaches the draw observer; replacing or clearing the resource reaches the
 * intrinsic-size observer. The loaded-resource reference is removed before its detach callback runs.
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

    /** Makes a new request the sole owner and invalidates callbacks from the previous request. */
    fun claim(owner: Any) {
        if (resourceOwner === owner) return
        resourceOwner = owner
        if (resource != null) {
            resource = null
            updateAttachedDrawable()
        }
    }

    /** Publishes a resource only when the request still owns this slot. */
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

    /** Clears only the resource currently owned by the request token. */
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
 * Callback state shared by the real Glide CustomTarget and its JVM regression tests.
 * A target remains active after an external clear, so Glide may deliver the same target again.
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

    /** Detaches the Painter synchronously before returning control to Glide. */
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

    /** Must be called before RequestManager.clear(target), which may call onLoadCleared reentrantly. */
    fun close() {
        if (!active) return
        active = false
        slot.clearOwned(owner, ownedResource)
        slot.releaseOwner(owner)
        ownedResource = null
    }
}

/**
 * Platform-free callback bridge used directly by AppImage's CustomTarget. The lifetime fence must
 * accept a resource before animation or dimension callbacks can run; late deliveries must not
 * mutate a Drawable which another target may already own. All callbacks run on the UI thread.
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
