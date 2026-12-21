package com.reelsaver.app

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator

/** Small helpers that make the UI feel fluid on high-refresh-rate screens. */
object Smooth {

    /** Material "emphasized decelerate" curve: quick start, long soft landing. */
    val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)

    /**
     * Asks Android to run this window at the display's highest refresh rate
     * (e.g. 120 Hz) at the current resolution. Android treats this as a request:
     * battery saver or the phone's own display settings can still lower it.
     */
    @Suppress("DEPRECATION")
    fun requestHighRefreshRate(activity: Activity) {
        try {
            val display = activity.windowManager.defaultDisplay ?: return
            val current = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            val lp = activity.window.attributes
            lp.preferredDisplayModeId = best.modeId
            lp.preferredRefreshRate = best.refreshRate
            activity.window.attributes = lp
        } catch (e: Exception) {
            // Not supported on this device: keep the default rate.
        }
    }

    /** Slides and fades the visible children of a screen in, one after another. */
    fun enter(parent: ViewGroup) {
        val offset = parent.resources.displayMetrics.density * 18
        var index = 0
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            child.alpha = 0f
            child.translationY = offset
            child.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(70L * index)
                .setDuration(420)
                .setInterpolator(emphasized)
                .withLayer()
                .start()
            index++
        }
    }

    /**
     * A rounded button background that shows a ripple spreading from the finger.
     * The ripple is clipped to the same rounded shape, so it never spills over the corners.
     */
    fun ripple(fill: Int, radius: Float, rippleColor: Int): RippleDrawable {
        val content = GradientDrawable().apply {
            cornerRadius = radius
            setColor(fill)
        }
        val mask = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    /** Buttons shrink slightly while pressed and spring back when released. */
    @SuppressLint("ClickableViewAccessibility")
    fun pressable(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).setInterpolator(emphasized).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(OvershootInterpolator(2.5f)).start()
            }
            false // let the normal click still happen
        }
    }
}
