@file:Suppress("unused", "UNUSED_PARAMETER")

package android.content

import android.content.res.Configuration
import android.content.res.Resources
import java.io.File
import java.util.Properties

interface SharedPreferences {
    interface Editor {
        fun putString(key: String, value: String?): Editor
        fun putInt(key: String, value: Int): Editor
        fun putLong(key: String, value: Long): Editor
        fun putBoolean(key: String, value: Boolean): Editor
        fun putFloat(key: String, value: Float): Editor
        fun remove(key: String): Editor
        fun clear(): Editor
        fun apply()
        fun commit(): Boolean
    }

    fun getString(key: String, defValue: String?): String?
    fun getInt(key: String, defValue: Int): Int
    fun getLong(key: String, defValue: Long): Long
    fun getBoolean(key: String, defValue: Boolean): Boolean
    fun getFloat(key: String, defValue: Float): Float
    fun contains(key: String): Boolean
    fun edit(): Editor
}

class JvmSharedPreferences(private val file: File) : SharedPreferences {
    private val props = Properties()

    init {
        if (file.exists()) {
            runCatching { file.inputStream().use { props.load(it) } }
        }
    }

    override fun getString(key: String, defValue: String?): String? = props.getProperty(key, defValue)
    override fun getInt(key: String, defValue: Int): Int = props.getProperty(key)?.toIntOrNull() ?: defValue
    override fun getLong(key: String, defValue: Long): Long = props.getProperty(key)?.toLongOrNull() ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = props.getProperty(key)?.toBooleanStrictOrNull() ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = props.getProperty(key)?.toFloatOrNull() ?: defValue
    override fun contains(key: String): Boolean = props.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, String?>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { pending[key] = value }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { pending[key] = value.toString() }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { pending[key] = value.toString() }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { pending[key] = value.toString() }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { pending[key] = value.toString() }
        override fun remove(key: String): SharedPreferences.Editor = apply { pending[key] = null }
        override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
        override fun apply() { commit() }
        override fun commit(): Boolean {
            synchronized(props) {
                if (clearAll) props.clear()
                pending.forEach { (k, v) -> if (v == null) props.remove(k) else props.setProperty(k, v) }
                file.parentFile?.mkdirs()
                runCatching { file.outputStream().use { props.store(it, null) } }
            }
            return true
        }
    }
}

open class Context(private val appDataDir: File = File(System.getProperty("user.home"), ".soratoon")) {
    companion object {
        const val MODE_PRIVATE = 0
        const val UI_MODE_SERVICE = "uimode"
        const val INPUT_METHOD_SERVICE = "input_method"
    }

    open val filesDir: File get() = File(appDataDir, "files").apply { mkdirs() }
    open val cacheDir: File get() = File(appDataDir, "cache").apply { mkdirs() }
    open val codeCacheDir: File get() = File(appDataDir, "code_cache").apply { mkdirs() }
    open val applicationContext: Context get() = this
    open val resources: Resources get() = Resources()
    open val packageName: String get() = "com.soratoon.desktop"
    open val classLoader: ClassLoader get() = this::class.java.classLoader

    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        JvmSharedPreferences(File(appDataDir, "prefs/$name.properties"))

    open fun getSystemService(name: String): Any? = null
}

open class Intent {
    constructor()
    constructor(action: String?)
    fun putExtra(name: String, value: String?): Intent = this
}

interface DialogInterface {
    interface OnKeyListener
    fun dismiss()
}
