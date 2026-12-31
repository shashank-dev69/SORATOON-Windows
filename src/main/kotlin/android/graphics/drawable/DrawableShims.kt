@file:Suppress("unused")

package android.graphics.drawable

open class Drawable
open class ColorDrawable(val color: Int = 0) : Drawable()
open class GradientDrawable : Drawable() {
    enum class Orientation { TOP_BOTTOM, LEFT_RIGHT }
}
