@file:Suppress("unused", "UNUSED_PARAMETER")

package android.text

open class SpannableStringBuilder(text: CharSequence = "") : CharSequence by text {
    fun append(text: CharSequence?): SpannableStringBuilder = this
    fun setSpan(what: Any?, start: Int, end: Int, flags: Int) {}
}
