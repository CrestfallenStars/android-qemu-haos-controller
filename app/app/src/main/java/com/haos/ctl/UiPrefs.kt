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
    private const val KEY_DASHBOARD_ORDER = "dashboard_card_order"
    private const val KEY_CARD_VIS_PREFIX = "dashboard_card_vis_"
    private const val KEY_CHART_VIS_PREFIX = "perf_chart_vis_"
    private const val KEY_CHART_X_STEP_SEC = "perf_chart_x_step_sec"
    private const val KEY_LANGUAGE = "app_language"

    const val LANG_SYSTEM = "system"
    const val LANG_EN = "en"
    const val LANG_ZH = "zh"

    const val LAUNCH_MODE_UNSET = ""
    const val LAUNCH_MODE_ROOT = "root"
    const val LAUNCH_MODE_NON_ROOT = "termux_non_root"

    const val CARD_CONTROL = "control"
    const val CARD_STATUS = "status"
    const val CARD_PHONE = "phone"
    const val CARD_PERF = "perf"

    val DEFAULT_DASHBOARD_CARDS = listOf(CARD_CONTROL, CARD_STATUS, CARD_PHONE, CARD_PERF)

    const val CHART_BARS = "bars"
    const val CHART_CPU = "cpu"
    const val CHART_QEMU_MEM = "qemu_mem"
    const val CHART_HOST_MEM = "host_mem"
    const val CHART_SWAP_PRESSURE = "swap_pressure"
    const val CHART_SERVICE_HEALTH = "service_health"
    const val CHART_LOG_ACTIVITY = "log_activity"
    const val CHART_STORAGE = "storage"

    /** Supported X-axis grid unit spacings (in seconds) and their matching visible time windows. */
    data class XAxisScale(
        val stepSec: Int,
        val windowSec: Int,
        private val labelRes: Int,
        private val labelFallback: String,
        private val shortLabelRes: Int,
        private val shortLabelFallback: String
    ) {
        val label: String get() = HaosApp.str(labelRes, labelFallback)
        val shortLabel: String get() = HaosApp.str(shortLabelRes, shortLabelFallback)
    }

    val CHART_X_SCALES = listOf(
        XAxisScale(10, 60, R.string.app_x_step_10, "10s per grid (last 1 min)", R.string.app_x_step_10_short, "10s/grid · 1m"),
        XAxisScale(30, 120, R.string.app_x_step_30, "30s per grid (last 2 min)", R.string.app_x_step_30_short, "30s/grid · 2m"),
        XAxisScale(60, 300, R.string.app_x_step_60, "1m per grid (last 5 min)", R.string.app_x_step_60_short, "1m/grid · 5m"),
        XAxisScale(120, 600, R.string.app_x_step_120, "2m per grid (last 10 min)", R.string.app_x_step_120_short, "2m/grid · 10m")
    )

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
        isDashboardCardVisible(c, CARD_PERF)

    fun setShowPerfMonitor(c: Context, show: Boolean) {
        setDashboardCardVisible(c, CARD_PERF, show)
    }

    /** Pure normalizer guaranteeing every known Dashboard card appears exactly once. */
    fun normalizeCardOrder(raw: String?): List<String> {
        val out = ArrayList<String>(DEFAULT_DASHBOARD_CARDS.size)
        if (!raw.isNullOrBlank()) {
            for (token in raw.split(',')) {
                val id = token.trim()
                if (id in DEFAULT_DASHBOARD_CARDS && id !in out) {
                    out.add(id)
                }
            }
        }
        for (id in DEFAULT_DASHBOARD_CARDS) {
            if (id !in out) out.add(id)
        }
        return out
    }

    fun dashboardCardOrder(c: Context): List<String> =
        normalizeCardOrder(prefs(c).getString(KEY_DASHBOARD_ORDER, null))

    fun setDashboardCardOrder(c: Context, order: List<String>) {
        val clean = normalizeCardOrder(order.joinToString(","))
        prefs(c).edit().putString(KEY_DASHBOARD_ORDER, clean.joinToString(",")).apply()
    }

    fun isDashboardCardVisible(c: Context, cardId: String): Boolean {
        if (cardId == CARD_CONTROL) return true
        val p = prefs(c)
        val key = KEY_CARD_VIS_PREFIX + cardId
        if (cardId == CARD_PERF && !p.contains(key)) {
            return p.getBoolean(KEY_PERF_MONITOR, true)
        }
        return p.getBoolean(key, true)
    }

    fun setDashboardCardVisible(c: Context, cardId: String, visible: Boolean) {
        if (cardId == CARD_CONTROL) return
        val editor = prefs(c).edit().putBoolean(KEY_CARD_VIS_PREFIX + cardId, visible)
        if (cardId == CARD_PERF) {
            editor.putBoolean(KEY_PERF_MONITOR, visible)
        }
        editor.apply()
    }

    fun resetDashboardLayout(c: Context) {
        val editor = prefs(c).edit()
            .putString(KEY_DASHBOARD_ORDER, DEFAULT_DASHBOARD_CARDS.joinToString(","))
            .putBoolean(KEY_PERF_MONITOR, true)
        for (id in DEFAULT_DASHBOARD_CARDS) {
            editor.putBoolean(KEY_CARD_VIS_PREFIX + id, true)
        }
        editor.apply()
    }

    fun isPerfChartEnabled(c: Context, chartId: String): Boolean {
        val defaultOn = chartId != CHART_LOG_ACTIVITY && chartId != CHART_STORAGE
        return prefs(c).getBoolean(KEY_CHART_VIS_PREFIX + chartId, defaultOn)
    }

    fun setPerfChartEnabled(c: Context, chartId: String, enabled: Boolean) {
        prefs(c).edit().putBoolean(KEY_CHART_VIS_PREFIX + chartId, enabled).apply()
    }

    fun chartXScaleForStep(stepSec: Int): XAxisScale =
        CHART_X_SCALES.firstOrNull { it.stepSec == stepSec } ?: CHART_X_SCALES[1]

    fun perfChartXScale(c: Context): XAxisScale =
        chartXScaleForStep(prefs(c).getInt(KEY_CHART_X_STEP_SEC, 30))

    fun setPerfChartXStepSec(c: Context, stepSec: Int) {
        val valid = chartXScaleForStep(stepSec).stepSec
        prefs(c).edit().putInt(KEY_CHART_X_STEP_SEC, valid).apply()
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

    fun language(c: Context): String =
        prefs(c).getString(KEY_LANGUAGE, LANG_SYSTEM) ?: LANG_SYSTEM

    fun setLanguage(c: Context, lang: String) {
        val clean = when (lang) {
            LANG_EN, LANG_ZH -> lang
            else -> LANG_SYSTEM
        }
        prefs(c).edit().putString(KEY_LANGUAGE, clean).apply()
    }
}
