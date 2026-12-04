package io.legado.app.ui.widget.recycler.scroller

interface FastScrollStateChangeListener {

    /**
     * 开始快速滚动时调用
     */
    fun onFastScrollStart(fastScroller: FastScroller)

    /**
     * 结束快速滚动时调用
     */
    fun onFastScrollStop(fastScroller: FastScroller)
}