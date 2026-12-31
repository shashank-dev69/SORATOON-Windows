@file:Suppress("unused", "UNUSED_PARAMETER")

package android.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

open class TextView : View {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    open var text: CharSequence? = ""
    open fun setTextColor(color: Int) {}
}

open class Button : TextView {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
}

open class ImageView : View {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
}

open class ProgressBar : View {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
}

open class FrameLayout : ViewGroup {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    open class LayoutParams(width: Int = -1, height: Int = -1) : ViewGroup.LayoutParams(width, height)
}

open class LinearLayout : ViewGroup {
    constructor(context: Context) : super(context)
    constructor(context: Context, attrs: AttributeSet?) : super(context, attrs)
    open class LayoutParams(width: Int = -1, height: Int = -1) : ViewGroup.LayoutParams(width, height)
}
