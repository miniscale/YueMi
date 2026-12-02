package io.legado.app.ui.widget.components.image

/** Serializes native decoder initialization/use against terminal dialog disposal. */
internal class AppImageLifetime {
    private var released = false

    @Synchronized
    fun <T> use(block: () -> T): T {
        check(!released) { "App image already released" }
        return block()
    }

    @Synchronized
    fun isReady(block: () -> Boolean): Boolean = !released && block()

    @Synchronized
    fun release(block: () -> Unit) {
        if (released) return
        released = true
        block()
    }
}
