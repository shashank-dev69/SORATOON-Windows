@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3.utils

import com.google.gson.Gson
import com.soratoon.desktop.data.AppDataDir
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object DataStore {
    private val gson = Gson()
    private val storeFile = File(AppDataDir, "cloudstream_datastore.json")
    private val cache = ConcurrentHashMap<String, String>()

    init {
        runCatching {
            if (storeFile.exists()) {
                val map = gson.fromJson(storeFile.readText(), Map::class.java) as? Map<*, *>
                map?.forEach { (k, v) ->
                    if (k is String && v is String) cache[k] = v
                }
            }
        }
    }

    private fun save() {
        runCatching {
            storeFile.parentFile?.mkdirs()
            storeFile.writeText(gson.toJson(cache))
        }
    }

    private fun key(folder: String?, path: String): String =
        if (folder.isNullOrBlank()) path else "$folder/$path"

    @JvmStatic
    fun <T : Any> getKey(path: String, folder: String? = null, clazz: Class<T>): T? {
        val raw = cache[key(folder, path)] ?: return null
        return runCatching { gson.fromJson(raw, clazz) }.getOrNull()
    }

    @JvmStatic
    inline fun <reified T : Any> getKey(path: String, folder: String? = null): T? {
        return getKey(path, folder, T::class.java)
    }

    @JvmStatic
    fun <T : Any> getKeyWithDefault(folder: String, path: String, defVal: T): T {
        return getKey(path, folder, defVal.javaClass) ?: defVal
    }

    @JvmStatic
    fun setKey(path: String, value: Any?) {
        if (value == null) removeKey(path) else {
            cache[path] = gson.toJson(value)
            save()
        }
    }

    @JvmStatic
    fun setKey(folder: String, path: String, value: Any?) {
        val k = key(folder, path)
        if (value == null) {
            cache.remove(k)
        } else {
            cache[k] = gson.toJson(value)
        }
        save()
    }

    @JvmStatic
    fun removeKey(path: String) {
        cache.remove(path)
        save()
    }

    @JvmStatic
    fun removeKey(folder: String, path: String) {
        cache.remove(key(folder, path))
        save()
    }

    @JvmStatic
    fun containsKey(folder: String, path: String): Boolean = cache.containsKey(key(folder, path))
}
