@file:Suppress("unused", "UNUSED_PARAMETER")

package android.app

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle

open class Application : Context() {
    interface ActivityLifecycleCallbacks {
        fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        fun onActivityStarted(activity: Activity) {}
        fun onActivityResumed(activity: Activity) {}
        fun onActivityPaused(activity: Activity) {}
        fun onActivityStopped(activity: Activity) {}
        fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        fun onActivityDestroyed(activity: Activity) {}
    }
}

open class Activity : Context() {
    open fun runOnUiThread(action: Runnable) {
        javax.swing.SwingUtilities.invokeLater(action)
    }
    open fun finish() {}
}

open class Dialog(val context: Context) : DialogInterface {
    open fun show() {}
    override fun dismiss() {}
    open fun setOnKeyListener(listener: DialogInterface.OnKeyListener?) {}
}

open class UiModeManager {
    open val currentModeType: Int get() = 0
}
