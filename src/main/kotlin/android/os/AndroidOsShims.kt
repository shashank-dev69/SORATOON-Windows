@file:Suppress("unused", "UNUSED_PARAMETER")

package android.os

object Build {
    object VERSION {
        @JvmField val SDK_INT: Int = 34
        @JvmField val RELEASE: String = "14"
    }
    @JvmField val MODEL: String = "Windows-Desktop"
    @JvmField val MANUFACTURER: String = "SORATOON"
    @JvmField val BRAND: String = "SORATOON"
}

open class Bundle {
    private val map = mutableMapOf<String, Any?>()
    fun putString(key: String, value: String?) { map[key] = value }
    fun getString(key: String): String? = map[key] as? String
    fun putBoolean(key: String, value: Boolean) { map[key] = value }
    fun getBoolean(key: String, defaultValue: Boolean = false): Boolean = (map[key] as? Boolean) ?: defaultValue
    fun putInt(key: String, value: Int) { map[key] = value }
    fun getInt(key: String, defaultValue: Int = 0): Int = (map[key] as? Int) ?: defaultValue
    fun putLong(key: String, value: Long) { map[key] = value }
    fun getLong(key: String, defaultValue: Long = 0L): Long = (map[key] as? Long) ?: defaultValue
    fun containsKey(key: String): Boolean = map.containsKey(key)
}

open class Looper {
    companion object {
        private val main = Looper()
        @JvmStatic fun getMainLooper(): Looper = main
        @JvmStatic fun myLooper(): Looper = main
    }
}

open class Handler(val looper: Looper = Looper.getMainLooper()) {
    fun post(r: Runnable): Boolean {
        javax.swing.SwingUtilities.invokeLater(r)
        return true
    }
    fun postDelayed(r: Runnable, delayMillis: Long): Boolean {
        Thread {
            runCatching { Thread.sleep(delayMillis) }
            javax.swing.SwingUtilities.invokeLater(r)
        }.start()
        return true
    }
}

object SystemClock {
    @JvmStatic fun elapsedRealtime(): Long = System.currentTimeMillis()
    @JvmStatic fun uptimeMillis(): Long = System.currentTimeMillis()
}

interface IBinder
