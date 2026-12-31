@file:Suppress("unused", "UNUSED_PARAMETER")

package android.graphics

open class Bitmap {
    enum class CompressFormat { JPEG, PNG, WEBP }
    enum class Config { ARGB_8888, RGB_565 }
}
open class Canvas
object Color {
    @JvmStatic fun parseColor(colorString: String): Int = 0
}
open class ColorFilter
open class Matrix
open class Paint {
    enum class Join { MITER, ROUND, BEVEL }
    enum class Style { FILL, STROKE, FILL_AND_STROKE }
}
open class Path
open class Typeface
