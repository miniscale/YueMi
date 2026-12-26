package io.legado.app.ui.widget.text

import android.annotation.SuppressLint
import android.content.Context
import android.text.method.LinkMovementMethod
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatTextView

/**
 * 嵌套惯性滚动 TextView
 */
class ScrollTextView(context: Context, attrs: AttributeSet?) :
    AppCompatTextView(context, attrs) {

    // TextView 构造期间可能先回调 onTextChanged 或 scrollTo，此时委托尚未初始化。
    private val scroll: TextScrollDelegate? = TextScrollDelegate(this, context)
    val scrollStateSettling = TextScrollDelegate.SETTLING

    init {
        movementMethod = LinkMovementMethod.getInstance()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        scroll?.updateBounds()
    }

    override fun onTextChanged(
        text: CharSequence,
        start: Int,
        lengthBefore: Int,
        lengthAfter: Int
    ) {
        super.onTextChanged(text, start, lengthBefore, lengthAfter)
        scroll?.updateBounds()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        scroll?.beforeDispatch(event)
        return super.dispatchTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val result = super.onTouchEvent(event)
        scroll?.afterTouch()
        return result
    }

    override fun scrollTo(x: Int, y: Int) {
        super.scrollTo(x, y.coerceAtMost(getMaxScrollOffset()))
    }

    override fun onDetachedFromWindow() {
        scroll?.detach()
        super.onDetachedFromWindow()
    }

    /** 内容高度是否超过视图高度。 */
    fun canScroll(): Boolean = getMaxScrollOffset() > 0

    /** 可滚动的最大偏移量（像素）。 */
    fun getMaxScrollOffset(): Int = scroll?.maxOffset ?: 0
}
