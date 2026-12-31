@file:Suppress("unused", "UNUSED_PARAMETER")

package androidx.core.view

import android.view.View
import androidx.core.graphics.Insets

open class WindowInsetsCompat {
    object Type {
        @JvmStatic fun systemBars(): Int = 1
        @JvmStatic fun ime(): Int = 2
        @JvmStatic fun navigationBars(): Int = 4
        @JvmStatic fun statusBars(): Int = 8
    }

    open fun getInsets(typeMask: Int): Insets = Insets.NONE
}

fun interface OnApplyWindowInsetsListener {
    fun onApplyWindowInsets(v: View, insets: WindowInsetsCompat): WindowInsetsCompat
}

object ViewCompat {
    @JvmStatic
    fun setOnApplyWindowInsetsListener(view: View, listener: OnApplyWindowInsetsListener?) {}
}
