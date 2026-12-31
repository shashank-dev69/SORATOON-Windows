@file:Suppress("unused", "UNUSED_PARAMETER")

package androidx.fragment.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup

open class Fragment {
    open val context: Context? = null
    open val activity: FragmentActivity? = null
    open val isAdded: Boolean = false
    open val view: View? = null
    open val arguments: Bundle? = null

    open fun onCreate(savedInstanceState: Bundle?) {}
    open fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? = null
    open fun onViewCreated(view: View, savedInstanceState: Bundle?) {}
    open fun onDestroyView() {}
    open fun onDestroy() {}
    open fun requireContext(): Context = context ?: Context()
    open fun requireActivity(): FragmentActivity = activity ?: FragmentActivity()
    open fun getChildFragmentManager(): FragmentManager = FragmentManager()
    open fun getParentFragmentManager(): FragmentManager = FragmentManager()
}

open class DialogFragment : Fragment() {
    open var dialog: Dialog? = null
    open var isCancelable: Boolean = true
    open fun onCreateDialog(savedInstanceState: Bundle?): Dialog = Dialog(requireContext())
    open fun show(manager: FragmentManager, tag: String?) {}
    open fun showNow(manager: FragmentManager, tag: String?) {}
    open fun dismiss() {}
    open fun dismissAllowingStateLoss() {}
}

open class FragmentTransaction {
    open fun add(fragment: Fragment, tag: String?): FragmentTransaction = this
    open fun add(containerViewId: Int, fragment: Fragment, tag: String?): FragmentTransaction = this
    open fun remove(fragment: Fragment): FragmentTransaction = this
    open fun commit(): Int = 0
    open fun commitAllowingStateLoss(): Int = 0
}

open class FragmentManager {
    abstract class FragmentLifecycleCallbacks {
        open fun onFragmentCreated(fm: FragmentManager, f: Fragment, savedInstanceState: Bundle?) {}
        open fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {}
    }

    open val isDestroyed: Boolean = false
    open val isStateSaved: Boolean = false
    open fun findFragmentByTag(tag: String?): Fragment? = null
    open fun beginTransaction(): FragmentTransaction = FragmentTransaction()
    open fun registerFragmentLifecycleCallbacks(cb: FragmentLifecycleCallbacks, recursive: Boolean) {}
    open fun unregisterFragmentLifecycleCallbacks(cb: FragmentLifecycleCallbacks) {}
}

open class FragmentActivity : Activity() {
    open val supportFragmentManager: FragmentManager = FragmentManager()
}
