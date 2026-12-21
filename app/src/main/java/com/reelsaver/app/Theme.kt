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

    // The two brand colours. Everything else is a tint or shade of one of them.
    const val TANGERINE = 0xFFFA6916.toInt() // main accent: actions, links, the spinner
    const val ICE = 0xFF9BD8FC.toInt()       // second accent: surfaces, borders, secondary buttons

    /** Accent used for progress indicators in both modes. */
    fun accent() = TANGERINE

    // Surfaces: a very light Ice tint in light mode, a deep Ice-blue night shade in dark mode.
    fun background(dark: Boolean) = Color.parseColor(if (dark) "#0B1A24" else "#F3FAFE")
    fun inputBackground(dark: Boolean) = Color.parseColor(if (dark) "#112A3A" else "#FFFFFF")
    fun inputStroke(dark: Boolean) = if (dark) Color.parseColor("#2F5873") else ICE

    // The darker lower edge of the link box gives it depth.
    fun inputEdge(dark: Boolean) = Color.parseColor(if (dark) "#0A1E2B" else "#B9D7EA")

    fun webBarBackground(dark: Boolean) = Color.parseColor(if (dark) "#112A3A" else "#DDF1FD")

    // Text: tinted toward Ice-blue so greys don't fight the palette.
    fun textPrimary(dark: Boolean) = Color.parseColor(if (dark) "#EAF6FD" else "#10202B")
    fun textSecondary(dark: Boolean) = Color.parseColor(if (dark) "#9FB8C8" else "#4A6475")
    fun textMuted(dark: Boolean) = Color.parseColor(if (dark) "#7C97A8" else "#58717F")
    fun statusText(dark: Boolean) = Color.parseColor(if (dark) "#D6EAF6" else "#1F3442")
    fun inputHint(dark: Boolean) = Color.parseColor(if (dark) "#7C97A8" else "#58717F")

    // Errors stay inside the palette: a deeper Tangerine (light mode) or a lighter one (dark mode).
    fun errorText(dark: Boolean) = Color.parseColor(if (dark) "#FF9A5C" else "#B93C00")

    // Links: Ice on dark; a darker Tangerine on light so small text stays readable.
    fun link(dark: Boolean) = if (dark) ICE else Color.parseColor("#C2500A")

    // Update banner: Ice itself in light mode, a deep Ice shade in dark mode.
    fun updateBarBackground(dark: Boolean) = if (dark) Color.parseColor("#163B52") else ICE
    fun updateBarText(dark: Boolean) = if (dark) ICE else Color.parseColor("#0B2A3B")

    // Buttons: Tangerine for the main action (dark text keeps it readable), Ice for the rest.
    fun downloadButton(dark: Boolean) = TANGERINE
    fun onDownloadButton() = Color.parseColor("#1A1208")
    fun secondaryButton(dark: Boolean) = if (dark) Color.parseColor("#24475E") else ICE

    // Ripples: Tangerine wash on Ice buttons (light), Ice wash on dark buttons, white wash on Tangerine.
    fun rippleOnSecondary(dark: Boolean) = if (dark) Color.parseColor("#669BD8FC") else Color.parseColor("#66FA6916")
    fun rippleOnDownload() = Color.parseColor("#80FFFFFF")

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
