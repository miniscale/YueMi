package io.legado.app.ui.book.changecover

/** 搜索代次与发布共用锁，保证切组后旧缓存、规则和网络回调都不能再发布。 */
internal class CoverSearchSession {
    private var generation = 0L

    @Synchronized
    fun begin(): Long = ++generation

    @Synchronized
    fun commit(identity: Long, action: () -> Unit): Boolean {
        if (identity != generation) return false
        action()
        return true
    }
}
