@file:Suppress("unused", "UNUSED_PARAMETER")

package android.view

import android.content.Context
import android.util.AttributeSet

open class View {
    constructor(context: Context)
    constructor(context: Context, attrs: AttributeSet?)

    open var visibility: Int = 0
    open fun setOnClickListener(l: OnClickListener?) {}
    open fun setOnFocusChangeListener(l: OnFocusChangeListener?) {}
    open fun setOnTouchListener(l: OnTouchListener?) {}
    open fun animate(): ViewPropertyAnimator = ViewPropertyAnimator()

    interface OnClickListener { fun onClick(v: View?) }
    interface OnFocusChangeListener { fun onFocusChange(v: View?, hasFocus: Boolean) }
    interface OnTouchListener { fun onTouch(v: View?, event: MotionEvent?): Boolean }
}

open class ViewGroup : View {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    open class LayoutParams(val width: Int = -1, val height: Int = -1)
    open fun addView(child: View?) {}
    open fun removeAllViews() {}
}

interface ViewParent
open class ViewPropertyAnimator {
    fun alpha(value: Float): ViewPropertyAnimator = this
    fun scaleX(value: Float): ViewPropertyAnimator = this
    fun scaleY(value: Float): ViewPropertyAnimator = this
    fun setDuration(duration: Long): ViewPropertyAnimator = this
    fun start() {}
}

open class KeyEvent {
    val keyCode: Int = 0
    val action: Int = 0
}

open class MotionEvent {
    val action: Int = 0
    val x: Float = 0f
    val y: Float = 0f
}

open class Window
open class LayoutInflater {
    companion object {
        @JvmStatic fun from(context: Context): LayoutInflater = LayoutInflater()
    }
}
