package com.reelsaver.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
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

    /** Darkens a colour so the lower edge of a raised surface reads as its shaded side. */
    private fun shade(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(color), r, g, b)
    }

    /**
     * A rounded 3D button background. A darker copy of the colour sits under the face as the
     * bottom edge, so the button looks raised. A ripple spreads from the finger, clipped to the
     * same rounded shape, so it never spills over the corners.
     */
    fun ripple(
        fill: Int,
        radius: Float,
        rippleColor: Int,
        depth: Int = (radius * 0.42f).toInt()
    ): RippleDrawable {
        val edge = GradientDrawable().apply {
            cornerRadius = radius
            setColor(shade(fill, 0.72f))
        }
        val face = GradientDrawable().apply {
            cornerRadius = radius
            setColor(fill)
        }
        val content = LayerDrawable(arrayOf<Drawable>(edge, face)).apply {
            setLayerInset(1, 0, 0, 0, depth)
        }
        val mask = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.BLACK)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    /**
     * A rounded 3D text box background: a face with a stroke above a darker bottom edge.
     * Pair it with view.elevation to add the soft drop shadow under the box.
     */
    fun raisedBox(
        fill: Int,
        edge: Int,
        stroke: Int,
        strokeWidth: Int,
        radius: Float,
        depth: Int
    ): LayerDrawable {
        val base = GradientDrawable().apply {
            cornerRadius = radius
            setColor(edge)
        }
        val face = GradientDrawable().apply {
            cornerRadius = radius
            setColor(fill)
            setStroke(strokeWidth, stroke)
        }
        return LayerDrawable(arrayOf<Drawable>(base, face)).apply {
            setLayerInset(1, 0, 0, 0, depth)
        }
    }

    /**
     * Buttons shrink and sink onto their 3D edge while pressed, then spring back when released.
     * The shadow gets smaller while pressed, which makes the button look pushed down.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun pressable(view: View, depthPx: Int = 0) {
        if (depthPx > 0) {
            // Keep the label centred on the raised face, not on the whole button.
            view.setPadding(
                view.paddingLeft,
                view.paddingTop,
                view.paddingRight,
                view.paddingBottom + depthPx
            )
            view.elevation = depthPx * 1.5f
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN ->
                    v.animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .translationY(depthPx.toFloat())
                        .translationZ(-depthPx * 0.8f)
                        .setDuration(90)
                        .setInterpolator(emphasized)
                        .start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .translationZ(0f)
                        .setDuration(260)
                        .setInterpolator(OvershootInterpolator(2.5f))
                        .start()
            }
            false // let the normal click still happen
        }
    }
}
