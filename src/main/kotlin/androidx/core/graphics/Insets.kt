package androidx.core.graphics

data class Insets(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    companion object {
        @JvmField val NONE = Insets(0, 0, 0, 0)
        @JvmStatic fun of(left: Int, top: Int, right: Int, bottom: Int) = Insets(left, top, right, bottom)
    }
}
