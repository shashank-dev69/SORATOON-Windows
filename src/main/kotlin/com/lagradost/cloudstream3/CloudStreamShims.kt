@file:Suppress("unused", "UNUSED_PARAMETER")

package com.lagradost.cloudstream3

import android.app.Activity
import android.app.Application
import android.content.Context
import com.lagradost.cloudstream3.utils.DataStore
import com.soratoon.desktop.data.AppDataDir

object CommonActivity {
    @JvmStatic
    var activity: Activity? = Activity()

    @JvmStatic
    fun showToast(message: String?, duration: Int? = null) {}
}

open class CloudStreamApp : Application() {
    companion object {
        @JvmStatic
        var context: Context? = Context(AppDataDir)

        @JvmStatic
        fun getActivity(): Activity? = CommonActivity.activity

        @JvmStatic
        inline fun <reified T : Any> getKey(path: String, folder: String? = null): T? {
            return DataStore.getKey(path, folder, T::class.java)
        }

        @JvmStatic
        fun <T : Any> getKey(path: String, folder: String?, clazz: Class<T>): T? {
            return DataStore.getKey(path, folder, clazz)
        }

        @JvmStatic
        fun setKey(path: String, value: Any?) {
            DataStore.setKey(path, value)
        }

        @JvmStatic
        fun setKey(folder: String, path: String, value: Any?) {
            DataStore.setKey(folder, path, value)
        }

        @JvmStatic
        fun removeKey(path: String) {
            DataStore.removeKey(path)
        }

        @JvmStatic
        fun removeKey(folder: String, path: String) {
            DataStore.removeKey(folder, path)
        }
    }
}
