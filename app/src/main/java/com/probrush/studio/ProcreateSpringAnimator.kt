package com.probrush.studio

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Physics-based motion helpers built on AndroidX [SpringAnimation].
 *
 *  - popovers morph out of their anchor icon (scale 0.82 -> 1, alpha 0 -> 1, bouncy)
 *  - drawers / timelines slide with real spring velocity
 *  - buttons get a tactile micro-bounce (0.92 -> 1) plus a CLOCK_TICK haptic
 */
object ProcreateSpringAnimator {

    private fun force(stiffness: Float, damping: Float): SpringForce =
        SpringForce().apply {
            this.stiffness = stiffness
            this.dampingRatio = damping
        }

    /** Anchor-aware popover morph: scales and fades in from [pivotX] / [pivotY]. */
    fun popIn(view: View, pivotX: Float, pivotY: Float) {
        view.pivotX = pivotX
        view.pivotY = pivotY
        view.alpha = 0f
        view.scaleX = 0.82f
        view.scaleY = 0.82f
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)

        val bouncy = force(SpringForce.STIFFNESS_MEDIUM, SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        val soft = force(SpringForce.STIFFNESS_MEDIUM, SpringForce.DAMPING_RATIO_NO_BOUNCE)

        val scaleY = SpringAnimation(view, SpringAnimation.SCALE_Y, 1f).setSpring(bouncy)
        scaleY.addEndListener { _, _, _, _ ->
            view.setLayerType(View.LAYER_TYPE_NONE, null)
        }
        SpringAnimation(view, SpringAnimation.SCALE_X, 1f).setSpring(bouncy).start()
        SpringAnimation(view, SpringAnimation.ALPHA, 1f).setSpring(soft).start()
        scaleY.start()
    }

    /** Slides a view horizontally to [targetX] with a spring (drawer open / close). */
    fun slideX(view: View, targetX: Float, bouncy: Boolean = false, onEnd: (() -> Unit)? = null) {
        val anim = SpringAnimation(view, SpringAnimation.TRANSLATION_X, targetX)
        anim.setSpring(
            force(
                SpringForce.STIFFNESS_MEDIUM,
                if (bouncy) SpringForce.DAMPING_RATIO_LOW_BOUNCY
                else SpringForce.DAMPING_RATIO_NO_BOUNCE
            )
        )
        anim.minimumVisibleChange = 0.5f
        if (onEnd != null) {
            anim.addEndListener { _, _, _, _ -> onEnd() }
        }
        anim.start()
    }

    /** Slides a view vertically to [targetY] with a spring (timeline show / hide). */
    fun slideY(view: View, targetY: Float, bouncy: Boolean = false, onEnd: (() -> Unit)? = null) {
        val anim = SpringAnimation(view, SpringAnimation.TRANSLATION_Y, targetY)
        anim.setSpring(
            force(
                SpringForce.STIFFNESS_MEDIUM,
                if (bouncy) SpringForce.DAMPING_RATIO_LOW_BOUNCY
                else SpringForce.DAMPING_RATIO_NO_BOUNCE
            )
        )
        anim.minimumVisibleChange = 0.5f
        if (onEnd != null) {
            anim.addEndListener { _, _, _, _ -> onEnd() }
        }
        anim.start()
    }

    /** Compresses the view to 0.92 on press. */
    fun press(view: View) {
        val f = force(SpringForce.STIFFNESS_HIGH, SpringForce.DAMPING_RATIO_NO_BOUNCE)
        SpringAnimation(view, SpringAnimation.SCALE_X, 0.92f).setSpring(f).start()
        SpringAnimation(view, SpringAnimation.SCALE_Y, 0.92f).setSpring(f).start()
    }

    /** Springs the view back to 1.0 on release. */
    fun release(view: View) {
        val f = force(SpringForce.STIFFNESS_MEDIUM, SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        SpringAnimation(view, SpringAnimation.SCALE_X, 1f).setSpring(f).start()
        SpringAnimation(view, SpringAnimation.SCALE_Y, 1f).setSpring(f).start()
    }

    /** Adds the tactile micro-bounce + CLOCK_TICK haptic to any number of buttons. */
    fun attachPressBounce(vararg views: View) {
        for (v in views) attachPressBounce(v)
    }

    fun attachPressBounce(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    press(v)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(v)
            }
            false
        }
    }
}
