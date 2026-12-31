@file:Suppress("unused", "UNUSED_PARAMETER")

package com.google.android.material.bottomsheet

import android.app.Dialog
import android.content.Context
import android.os.Bundle
import android.view.View
import androidx.fragment.app.DialogFragment

open class BottomSheetBehavior<V : View> {
    companion object {
        const val STATE_EXPANDED = 3
        const val STATE_COLLAPSED = 4
        const val STATE_HIDDEN = 5

        @JvmStatic
        fun <V : View> from(view: V): BottomSheetBehavior<V> = BottomSheetBehavior()
    }

    open var state: Int = STATE_EXPANDED
    open var isDraggable: Boolean = true
    open var skipCollapsed: Boolean = true
}

open class BottomSheetDialog(context: Context, theme: Int = 0) : Dialog(context) {
    open val behavior: BottomSheetBehavior<View> = BottomSheetBehavior()
}

open class BottomSheetDialogFragment : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog = BottomSheetDialog(requireContext())
}
