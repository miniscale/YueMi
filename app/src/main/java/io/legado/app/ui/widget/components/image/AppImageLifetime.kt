package io.legado.app.ui.widget.components.image

/** 将原生解码器的初始化、使用与对话框的最终释放串行化。 */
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
