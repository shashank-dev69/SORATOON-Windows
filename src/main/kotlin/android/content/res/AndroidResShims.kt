@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content.res

import android.util.DisplayMetrics

open class Configuration {
    @JvmField var uiMode: Int = 0
    companion object {
        const val UI_MODE_TYPE_MASK = 15
        const val UI_MODE_TYPE_TELEVISION = 4
    }
}

open class Resources {
    open val displayMetrics: DisplayMetrics = DisplayMetrics()
    open val configuration: Configuration = Configuration()
}

open class ColorStateList
