package com.reelsaver.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowInsetsController

/** Colours for dark and light mode. The app follows the phone by default; the user can switch. */
object Theme {
    private const val PREFS = "reel_saver_theme"
    private const val KEY_MODE = "theme_mode"

    fun isDark(context: Context): Boolean {
        val mode = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null)
        if (mode == "dark") return true
        if (mode == "light") return false
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    /** Switches between dark and light mode and rebuilds the screen. */
    fun toggle(activity: Activity) {
        val next = if (isDark(activity)) "light" else "dark"
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, next).apply()
        activity.recreate()
    }

    fun background(dark: Boolean) = Color.parseColor(if (dark) "#111827" else "#FFFFFF")
    fun textPrimary(dark: Boolean) = Color.parseColor(if (dark) "#F9FAFB" else "#111827")
    fun textSecondary(dark: Boolean) = Color.parseColor(if (dark) "#9CA3AF" else "#6B7280")
    fun textMuted(dark: Boolean) = Color.parseColor(if (dark) "#6B7280" else "#9CA3AF")
    fun statusText(dark: Boolean) = Color.parseColor(if (dark) "#E5E7EB" else "#374151")
    fun errorText(dark: Boolean) = Color.parseColor(if (dark) "#FCA5A5" else "#B91C1C")
    fun link(dark: Boolean) = Color.parseColor(if (dark) "#93C5FD" else "#2563EB")
    fun inputBackground(dark: Boolean) = Color.parseColor(if (dark) "#1F2937" else "#FFFFFF")
    fun inputStroke(dark: Boolean) = Color.parseColor(if (dark) "#4B5563" else "#D1D5DB")
    fun inputHint(dark: Boolean) = Color.parseColor(if (dark) "#6B7280" else "#9CA3AF")
    fun updateBarBackground(dark: Boolean) = Color.parseColor(if (dark) "#1E3A8A" else "#DBEAFE")
    fun updateBarText(dark: Boolean) = Color.parseColor(if (dark) "#DBEAFE" else "#1E3A8A")
    fun downloadButton(dark: Boolean) = Color.parseColor(if (dark) "#2563EB" else "#1F2937")
    fun secondaryButton(dark: Boolean) = Color.parseColor(if (dark) "#374151" else "#E5E7EB")
    fun webBarBackground(dark: Boolean) = Color.parseColor(if (dark) "#1F2937" else "#F3F4F6")

    /** Paints the status bar and the navigation bar to match the mode. Call this after setContentView. */
    fun applyBars(activity: Activity, dark: Boolean) {
        try {
            val window = activity.window
            @Suppress("DEPRECATION")
            window.statusBarColor = background(dark)
            @Suppress("DEPRECATION")
            window.navigationBarColor = background(dark)
            if (Build.VERSION.SDK_INT >= 30) {
                val controller = window.insetsController ?: return
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                controller.setSystemBarsAppearance(if (dark) 0 else mask, mask)
            } else {
                @Suppress("DEPRECATION")
                var flags = window.decorView.systemUiVisibility
                flags = if (dark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                        else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = flags
            }
        } catch (e: Exception) {
            // Bar colors are cosmetic. Never let them close the app.
        }
    }
}
