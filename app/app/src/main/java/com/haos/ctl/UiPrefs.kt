package com.haos.ctl

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate

/** UI-only preferences. Business settings live in Termux app.config.json. */
object UiPrefs {

    private const val PREFS = "ui"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_FOLLOW_FONT = "follow_system_font"
    private const val KEY_FONT_GEN = "font_generation"
    private const val KEY_MEMORY_INDICATOR = "show_memory_indicator"
    private const val KEY_PERF_MONITOR = "show_perf_monitor"
    private const val KEY_FOLLOW_FONT_SCALE = "follow_system_font_scale"
    private const val KEY_FONT_SCALE = "font_scale"
    private const val KEY_FONT_SCALE_CUSTOM = "font_scale_custom"
    private const val KEY_WIZARD_SKIPPED = "setup_wizard_skipped"
    private const val KEY_LAUNCH_MODE = "launch_mode"

    const val LAUNCH_MODE_UNSET = ""
    const val LAUNCH_MODE_ROOT = "root"
    const val LAUNCH_MODE_NON_ROOT = "termux_non_root"

    const val MIN_FONT_SCALE = 0.8f
    const val MAX_FONT_SCALE = 1.4f

    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun themeMode(c: Context): String =
        prefs(c).getString(KEY_THEME, THEME_SYSTEM) ?: THEME_SYSTEM

    fun setThemeMode(c: Context, mode: String) {
        prefs(c).edit().putString(KEY_THEME, mode).apply()
    }

    fun nightMode(c: Context): Int = when (themeMode(c)) {
        THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
        THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
        else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
    }

    /** Resolves whether the current effective UI mode should render dark. */
    fun isDarkEffective(c: Context, config: Configuration = c.applicationContext.resources.configuration): Boolean =
        when (themeMode(c)) {
            THEME_DARK -> true
            THEME_LIGHT -> false
            else -> (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }

    /** Default is the bundled Noto Sans SC variable font; enable this to follow the device system font. */
    fun followSystemFont(c: Context): Boolean = prefs(c).getBoolean(KEY_FOLLOW_FONT, false)

    fun setFollowSystemFont(c: Context, follow: Boolean) {
        if (follow == followSystemFont(c)) return
        prefs(c).edit()
            .putBoolean(KEY_FOLLOW_FONT, follow)
            .putInt(KEY_FONT_GEN, fontGeneration(c) + 1)
            .apply()
    }

    fun useCustomFont(c: Context): Boolean = !followSystemFont(c)

    fun fontGeneration(c: Context): Int = prefs(c).getInt(KEY_FONT_GEN, 0)

    fun followSystemFontScale(c: Context): Boolean =
        prefs(c).getBoolean(KEY_FOLLOW_FONT_SCALE, true)

    fun setFollowSystemFontScale(c: Context, follow: Boolean) {
        if (follow == followSystemFontScale(c)) return
        prefs(c).edit()
            .putBoolean(KEY_FOLLOW_FONT_SCALE, follow)
            .putInt(KEY_FONT_GEN, fontGeneration(c) + 1)
            .apply()
    }

    fun fontScale(c: Context): Float =
        prefs(c).getFloat(KEY_FONT_SCALE, 1.0f)
            .coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)

    fun effectiveFontScale(c: Context): Float =
        if (followSystemFontScale(c)) {
            c.applicationContext.resources.configuration.fontScale.coerceAtLeast(0.5f)
        } else {
            fontScale(c)
        }

    fun hasCustomFontScale(c: Context): Boolean =
        prefs(c).getBoolean(KEY_FONT_SCALE_CUSTOM, false)

    fun setFontScale(c: Context, scale: Float) {
        val value = scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
        if (value == fontScale(c) && hasCustomFontScale(c)) return
        prefs(c).edit()
            .putFloat(KEY_FONT_SCALE, value)
            .putBoolean(KEY_FONT_SCALE_CUSTOM, true)
            .putInt(KEY_FONT_GEN, fontGeneration(c) + 1)
            .apply()
    }

    fun showMemoryIndicator(c: Context): Boolean =
        prefs(c).getBoolean(KEY_MEMORY_INDICATOR, true)

    fun setShowMemoryIndicator(c: Context, show: Boolean) {
        prefs(c).edit().putBoolean(KEY_MEMORY_INDICATOR, show).apply()
    }

    fun showPerfMonitor(c: Context): Boolean =
        prefs(c).getBoolean(KEY_PERF_MONITOR, true)

    fun setShowPerfMonitor(c: Context, show: Boolean) {
        prefs(c).edit().putBoolean(KEY_PERF_MONITOR, show).apply()
    }

    fun setupWizardSkipped(c: Context): Boolean =
        prefs(c).getBoolean(KEY_WIZARD_SKIPPED, false)

    fun setSetupWizardSkipped(c: Context, skipped: Boolean) {
        prefs(c).edit().putBoolean(KEY_WIZARD_SKIPPED, skipped).apply()
    }

    fun launchMode(c: Context): String =
        prefs(c).getString(KEY_LAUNCH_MODE, LAUNCH_MODE_UNSET) ?: LAUNCH_MODE_UNSET

    fun setLaunchMode(c: Context, mode: String) {
        prefs(c).edit().putString(KEY_LAUNCH_MODE, mode).apply()
    }
}
