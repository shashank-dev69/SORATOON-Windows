@file:Suppress("unused")

package android.animation

interface TimeInterpolator
open class ValueAnimator {
    interface AnimatorUpdateListener {
        fun onAnimationUpdate(animation: ValueAnimator)
    }
}
