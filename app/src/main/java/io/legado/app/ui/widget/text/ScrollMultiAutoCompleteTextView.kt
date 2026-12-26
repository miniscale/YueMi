package io.legado.app.ui.widget.text

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import androidx.appcompat.widget.AppCompatMultiAutoCompleteTextView

/**
 * 嵌套惯性滚动 MultiAutoCompleteTextView
 */
open class ScrollMultiAutoCompleteTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : AppCompatMultiAutoCompleteTextView(context, attrs) {

    // TextView 构造期间可能先回调 onTextChanged 或 scrollTo，此时委托尚未初始化。
    private val scroll: TextScrollDelegate? = TextScrollDelegate(this, context)
    val scrollStateSettling = TextScrollDelegate.SETTLING

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            isLocalePreferredLineHeightForMinimumUsed = false
        }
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
        super.scrollTo(x, y.coerceAtMost(scroll?.maxOffset ?: 0))
    }

    override fun onDetachedFromWindow() {
        scroll?.detach()
        super.onDetachedFromWindow()
    }
}
