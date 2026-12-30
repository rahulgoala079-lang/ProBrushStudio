package com.probrush.studio

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Physics-based motion helpers built on AndroidX [SpringAnimation].
 *
 *  - popovers morph out of their anchor icon (scale 0.82 -> 1, alpha 0 -> 1)
 *  - drawers / timelines slide with real spring velocity
 *  - buttons get a tactile micro-bounce (0.92 -> 1) plus a CLOCK_TICK haptic
 *
 * Safety rules (this file used to crash on every button tap):
 *  - `SpringAnimation` is NEVER used on `ALPHA` (it needs a special
 *    minimumVisibleChange); alpha uses a plain [ViewPropertyAnimator].
 *  - every spring sets a valid `minimumVisibleChange` and a finite SpringForce.
 *  - every call is wrapped in try/catch with a ViewPropertyAnimator fallback, so an
 *    animation problem can never take the app down.
 */
object ProcreateSpringAnimator {

    /** Small enough to never stop a scale spring early (also valid for alpha-sized deltas). */
    private const val MIN_SCALE = DynamicAnimation.MIN_VISIBLE_CHANGE_ALPHA
    private const val MIN_TRANSLATION = 1f

    private fun force(stiffness: Float, damping: Float): SpringForce {
        val s = if (stiffness.isFinite() && stiffness > 0f) stiffness else SpringForce.STIFFNESS_MEDIUM
        val d = if (damping.isFinite() && damping >= 0f) damping else SpringForce.DAMPING_RATIO_NO_BOUNCY
        return SpringForce().setStiffness(s).setDampingRatio(d)
    }

    /** Anchor-aware popover morph: scales and fades in from [pivotX] / [pivotY]. */
    fun popIn(view: View, pivotX: Float, pivotY: Float) {
        if (view.width <= 0 || view.height <= 0) {
            // Not measured yet: wait for the first layout pass instead of using NaN pivots.
            view.post { popIn(view, pivotX, pivotY) }
            return
        }
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        val px = if (pivotX.isFinite()) pivotX else w * 0.5f
        val py = if (pivotY.isFinite()) pivotY else h * 0.5f
        try {
            view.pivotX = px.coerceIn(0f, w.coerceAtLeast(1f))
            view.pivotY = py.coerceIn(0f, h.coerceAtLeast(1f))
            view.alpha = 0f
            view.scaleX = 0.82f
            view.scaleY = 0.82f
            view.setLayerType(View.LAYER_TYPE_HARDWARE, null)

            // Alpha: plain ViewPropertyAnimator (no SpringAnimation on ALPHA).
            view.animate()
                .alpha(1f)
                .setDuration(180L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            val bouncy = force(SpringForce.STIFFNESS_MEDIUM, SpringForce.DAMPING_RATIO_LOW_BOUNCY)
            val sx = SpringAnimation(view, SpringAnimation.SCALE_X, 1f).setSpring(bouncy)
            val sy = SpringAnimation(view, SpringAnimation.SCALE_Y, 1f).setSpring(bouncy)
            sx.setMinimumVisibleChange(MIN_SCALE)
            sy.setMinimumVisibleChange(MIN_SCALE)
            sy.addEndListener { _, _, _, _ ->
                view.setLayerType(View.LAYER_TYPE_NONE, null)
            }
            sx.start()
            sy.start()
        } catch (e: Exception) {
            view.alpha = 1f
            view.scaleX = 1f
            view.scaleY = 1f
            view.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    /** Slides a view horizontally to [targetX] with a spring (drawer open / close). */
    fun slideX(view: View, targetX: Float, bouncy: Boolean = false, onEnd: (() -> Unit)? = null) {
        val target = if (targetX.isFinite()) targetX else 0f
        try {
            val anim = SpringAnimation(view, SpringAnimation.TRANSLATION_X, target)
            anim.setSpring(
                force(
                    SpringForce.STIFFNESS_MEDIUM,
                    if (bouncy) SpringForce.DAMPING_RATIO_LOW_BOUNCY
                    else SpringForce.DAMPING_RATIO_NO_BOUNCY
                )
            )
            anim.setMinimumVisibleChange(MIN_TRANSLATION)
            if (onEnd != null) anim.addEndListener { _, _, _, _ -> onEnd() }
            anim.start()
        } catch (e: Exception) {
            view.translationX = target
            onEnd?.invoke()
        }
    }

    /** Slides a view vertically to [targetY] with a spring (timeline show / hide). */
    fun slideY(view: View, targetY: Float, bouncy: Boolean = false, onEnd: (() -> Unit)? = null) {
        val target = if (targetY.isFinite()) targetY else 0f
        try {
            val anim = SpringAnimation(view, SpringAnimation.TRANSLATION_Y, target)
            anim.setSpring(
                force(
                    SpringForce.STIFFNESS_MEDIUM,
                    if (bouncy) SpringForce.DAMPING_RATIO_LOW_BOUNCY
                    else SpringForce.DAMPING_RATIO_NO_BOUNCY
                )
            )
            anim.setMinimumVisibleChange(MIN_TRANSLATION)
            if (onEnd != null) anim.addEndListener { _, _, _, _ -> onEnd() }
            anim.start()
        } catch (e: Exception) {
            view.translationY = target
            onEnd?.invoke()
        }
    }

    /** Compresses the view to 0.92 on press. */
    fun press(view: View) {
        try {
            val f = force(SpringForce.STIFFNESS_HIGH, SpringForce.DAMPING_RATIO_NO_BOUNCY)
            val sx = SpringAnimation(view, SpringAnimation.SCALE_X, 0.92f).setSpring(f)
            val sy = SpringAnimation(view, SpringAnimation.SCALE_Y, 0.92f).setSpring(f)
            sx.setMinimumVisibleChange(MIN_SCALE)
            sy.setMinimumVisibleChange(MIN_SCALE)
            sx.start()
            sy.start()
        } catch (e: Exception) {
            view.scaleX = 0.92f
            view.scaleY = 0.92f
        }
    }

    /** Springs the view back to 1.0 on release. */
    fun release(view: View) {
        try {
            val f = force(SpringForce.STIFFNESS_MEDIUM, SpringForce.DAMPING_RATIO_LOW_BOUNCY)
            val sx = SpringAnimation(view, SpringAnimation.SCALE_X, 1f).setSpring(f)
            val sy = SpringAnimation(view, SpringAnimation.SCALE_Y, 1f).setSpring(f)
            sx.setMinimumVisibleChange(MIN_SCALE)
            sy.setMinimumVisibleChange(MIN_SCALE)
            sx.start()
            sy.start()
        } catch (e: Exception) {
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    /**
     * Adds the tactile micro-bounce + CLOCK_TICK haptic to any number of buttons.
     * The listener always returns false so the normal OnClickListener still fires.
     */
    fun attachPressBounce(vararg views: View) {
        for (v in views) attachPressBounce(v)
    }

    fun attachPressBounce(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    try {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } catch (e: Exception) {
                        // ignore: device without haptics
                    }
                    press(v)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> release(v)
            }
            false
        }
    }
}
