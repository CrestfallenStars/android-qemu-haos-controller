package com.haos.ctl

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Resolves and smoothly animates the complete light/dark color palette in-place
 * within a single Window (zero Activity recreation, zero screenshots, zero black frames).
 */
data class ThemePalette(
    val isDark: Boolean,
    val bg: Int,
    val surface: Int,
    val surfaceSubtle: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val divider: Int,
    val guideRail: Int,
    val progressTrack: Int,
    val primary: Int,
    val primaryDark: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val buttonPrimary: Int,
    val buttonDanger: Int,
    val accent: Int,
    val ok: Int,
    val okBg: Int,
    val okBorder: Int,
    val warn: Int,
    val warnBg: Int,
    val warnBorder: Int,
    val caution: Int,
    val cautionBg: Int,
    val idleBg: Int,
    val infoBg: Int,
    val infoBorder: Int,
    val muted: Int,
    val navSelected: Int,
    val navNormal: Int,
    val navIndicator: Int
) {
    companion object {
        fun forMode(context: Context, dark: Boolean): ThemePalette {
            val cfg = Configuration(context.resources.configuration)
            val nightBits = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
            val themed = context.createConfigurationContext(cfg)
            fun c(id: Int): Int = ContextCompat.getColor(themed, id)
            return ThemePalette(
                isDark = dark,
                bg = c(R.color.bg),
                surface = c(R.color.surface),
                surfaceSubtle = c(R.color.surface_subtle),
                textPrimary = c(R.color.text_primary),
                textSecondary = c(R.color.text_secondary),
                divider = c(R.color.divider),
                guideRail = c(R.color.guide_rail),
                progressTrack = c(R.color.progress_track),
                primary = c(R.color.primary),
                primaryDark = c(R.color.primaryDark),
                primaryContainer = c(R.color.primary_container),
                onPrimaryContainer = c(R.color.on_primary_container),
                buttonPrimary = c(R.color.button_primary),
                buttonDanger = c(R.color.button_danger),
                accent = c(R.color.accent),
                ok = c(R.color.ok),
                okBg = c(R.color.ok_bg),
                okBorder = c(R.color.ok_border),
                warn = c(R.color.warn),
                warnBg = c(R.color.warn_bg),
                warnBorder = c(R.color.warn_border),
                caution = c(R.color.caution),
                cautionBg = c(R.color.caution_bg),
                idleBg = c(R.color.idle_bg),
                infoBg = c(R.color.info_bg),
                infoBorder = c(R.color.info_border),
                muted = c(R.color.muted),
                navSelected = c(R.color.nav_selected),
                navNormal = c(R.color.nav_normal),
                navIndicator = c(R.color.nav_indicator)
            )
        }

        fun lerp(a: ThemePalette, b: ThemePalette, fraction: Float): ThemePalette {
            val t = fraction.coerceIn(0f, 1f)
            if (t <= 0f) return a
            if (t >= 1f) return b
            return ThemePalette(
                isDark = if (t < 0.5f) a.isDark else b.isDark,
                bg = lerpColor(a.bg, b.bg, t),
                surface = lerpColor(a.surface, b.surface, t),
                surfaceSubtle = lerpColor(a.surfaceSubtle, b.surfaceSubtle, t),
                textPrimary = lerpColor(a.textPrimary, b.textPrimary, t),
                textSecondary = lerpColor(a.textSecondary, b.textSecondary, t),
                divider = lerpColor(a.divider, b.divider, t),
                guideRail = lerpColor(a.guideRail, b.guideRail, t),
                progressTrack = lerpColor(a.progressTrack, b.progressTrack, t),
                primary = lerpColor(a.primary, b.primary, t),
                primaryDark = lerpColor(a.primaryDark, b.primaryDark, t),
                primaryContainer = lerpColor(a.primaryContainer, b.primaryContainer, t),
                onPrimaryContainer = lerpColor(a.onPrimaryContainer, b.onPrimaryContainer, t),
                buttonPrimary = lerpColor(a.buttonPrimary, b.buttonPrimary, t),
                buttonDanger = lerpColor(a.buttonDanger, b.buttonDanger, t),
                accent = lerpColor(a.accent, b.accent, t),
                ok = lerpColor(a.ok, b.ok, t),
                okBg = lerpColor(a.okBg, b.okBg, t),
                okBorder = lerpColor(a.okBorder, b.okBorder, t),
                warn = lerpColor(a.warn, b.warn, t),
                warnBg = lerpColor(a.warnBg, b.warnBg, t),
                warnBorder = lerpColor(a.warnBorder, b.warnBorder, t),
                caution = lerpColor(a.caution, b.caution, t),
                cautionBg = lerpColor(a.cautionBg, b.cautionBg, t),
                idleBg = lerpColor(a.idleBg, b.idleBg, t),
                infoBg = lerpColor(a.infoBg, b.infoBg, t),
                infoBorder = lerpColor(a.infoBorder, b.infoBorder, t),
                muted = lerpColor(a.muted, b.muted, t),
                navSelected = lerpColor(a.navSelected, b.navSelected, t),
                navNormal = lerpColor(a.navNormal, b.navNormal, t),
                navIndicator = lerpColor(a.navIndicator, b.navIndicator, t)
            )
        }

        fun lerpColor(start: Int, end: Int, t: Float): Int {
            val a = ((start ushr 24) and 0xFF) + (((end ushr 24) and 0xFF) - ((start ushr 24) and 0xFF)) * t
            val r = ((start ushr 16) and 0xFF) + (((end ushr 16) and 0xFF) - ((start ushr 16) and 0xFF)) * t
            val g = ((start ushr 8) and 0xFF) + (((end ushr 8) and 0xFF) - ((start ushr 8) and 0xFF)) * t
            val b = (start and 0xFF) + ((end and 0xFF) - (start and 0xFF)) * t
            return (a.roundToInt().coerceIn(0, 255) shl 24) or
                (r.roundToInt().coerceIn(0, 255) shl 16) or
                (g.roundToInt().coerceIn(0, 255) shl 8) or
                b.roundToInt().coerceIn(0, 255)
        }
    }
}

/** Optional callback for Fragments that re-bind dynamic status tones after theme changes. */
interface ThemeAware {
    fun onThemeUpdated(palette: ThemePalette)
}

object ThemeApplier {

    private enum class BgRole {
        NONE,
        BG,
        SURFACE,
        DIVIDER,
        GUIDE_RAIL,
        CARD,
        METRIC_TILE,
        CODE_BOX,
        BOTTOM_NAV,
        BACK_BTN,
        NAV_INDICATOR,
        PILL_OK,
        PILL_BAD,
        BANNER_WARN,
        PILL_CAUTION,
        PILL_IDLE,
        PILL_INFO,
        BTN_SOFT,
        BTN_TONAL,
        BTN_PRIMARY,
        BTN_DANGER,
        BTN_LINK
    }

    private enum class FgRole {
        NONE,
        TEXT_PRIMARY,
        TEXT_SECONDARY,
        PRIMARY,
        ON_PRIMARY_CONTAINER,
        OK,
        WARN,
        CAUTION,
        MUTED,
        NAV_SELECTED,
        NAV_NORMAL
    }

    private val CHECKED_STATE = intArrayOf(android.R.attr.state_checked)
    private val DEFAULT_STATE = intArrayOf()

    /** Updates window background, status bar, navigation bar, and system bar icon luminance. */
    fun applyWindow(activity: Activity, palette: ThemePalette, finalLightBars: Boolean = !palette.isDark) {
        val window = activity.window ?: return
        window.setBackgroundDrawable(ColorDrawable(palette.bg))
        window.statusBarColor = palette.surface
        window.navigationBarColor = palette.surface
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.isAppearanceLightStatusBars = finalLightBars
        ctrl.isAppearanceLightNavigationBars = finalLightBars
    }

    /** Captures semantic color roles from the view tree using [refPalette] (light or dark). */
    fun captureRoles(root: View, refPalette: ThemePalette) {
        if (root is NoticeBannerView) return
        classifyView(root, refPalette, force = false)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                captureRoles(root.getChildAt(i), refPalette)
            }
        }
    }

    /** Applies [palette] colors to every classified view in the tree. */
    fun applyToTree(root: View, palette: ThemePalette, refPalette: ThemePalette? = null) {
        if (root is NoticeBannerView) {
            root.applyPalette(palette)
            return
        }
        if (refPalette != null) {
            classifyView(root, refPalette, force = false)
        }
        applyView(root, palette)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                applyToTree(root.getChildAt(i), palette, refPalette)
            }
        }
    }

    private fun classifyView(v: View, pal: ThemePalette, force: Boolean) {
        val density = v.resources.displayMetrics.density
        val bgHash = System.identityHashCode(v.background)
        val cachedHash = v.getTag(R.id.tag_theme_bg_hash) as? Int
        if (force || cachedHash == null || cachedHash != bgHash) {
            val role = detectBgRole(v, pal, density)
            v.setTag(R.id.tag_theme_bg_role, role)
            v.setTag(R.id.tag_theme_bg_hash, bgHash)
        }

        val cachedFg = v.getTag(R.id.tag_theme_fg_role) as? FgRole
        if (force || cachedFg == null || isFgStale(v, cachedFg, pal)) {
            val fgRole = detectFgRole(v, pal)
            v.setTag(R.id.tag_theme_fg_role, fgRole)
        }

        if (v is EditText && (force || v.getTag(R.id.tag_theme_hint_role) == null)) {
            v.setTag(R.id.tag_theme_hint_role, FgRole.TEXT_SECONDARY)
        }
    }

    private fun detectBgRole(v: View, pal: ThemePalette, density: Float): BgRole {
        if (v is MaterialButton) {
            val tint = v.backgroundTintList?.defaultColor ?: Color.TRANSPARENT
            return when {
                tint == Color.TRANSPARENT -> BgRole.BTN_LINK
                tint == pal.surfaceSubtle -> BgRole.BTN_SOFT
                tint == pal.primaryContainer -> BgRole.BTN_TONAL
                tint == pal.buttonDanger -> BgRole.BTN_DANGER
                tint == pal.buttonPrimary -> BgRole.BTN_PRIMARY
                else -> BgRole.NONE
            }
        }

        val bg = v.background ?: return BgRole.NONE
        return when (bg) {
            is ColorDrawable -> when (bg.color) {
                pal.bg -> BgRole.BG
                pal.surface -> BgRole.SURFACE
                pal.divider -> BgRole.DIVIDER
                pal.guideRail -> BgRole.GUIDE_RAIL
                else -> BgRole.NONE
            }
            // RippleDrawable extends LayerDrawable, so check RippleDrawable first!
            is RippleDrawable -> {
                if (v.id == R.id.btnBack) BgRole.BACK_BTN else BgRole.NONE
            }
            is LayerDrawable -> {
                if (bg.numberOfLayers == 2 &&
                    bg.getDrawable(0) is GradientDrawable &&
                    bg.getDrawable(1) is GradientDrawable
                ) {
                    BgRole.BOTTOM_NAV
                } else {
                    BgRole.NONE
                }
            }
            is GradientDrawable -> {
                val fill = bg.color?.defaultColor ?: return BgRole.NONE
                when (fill) {
                    pal.surface -> BgRole.CARD
                    pal.surfaceSubtle -> {
                        val r10 = 10f * density
                        val r6 = 6f * density
                        if (abs(bg.cornerRadius - r10) < 1.5f * density || abs(bg.cornerRadius - r6) < 1.5f * density) {
                            BgRole.CODE_BOX
                        } else {
                            BgRole.METRIC_TILE
                        }
                    }
                    pal.navIndicator, pal.infoBg -> {
                        if (bg.cornerRadius > 30f * density) BgRole.PILL_INFO else BgRole.NAV_INDICATOR
                    }
                    pal.okBg -> BgRole.PILL_OK
                    pal.warnBg -> if (abs(bg.cornerRadius - 14f * density) < 2f * density) BgRole.BANNER_WARN else BgRole.PILL_BAD
                    pal.cautionBg -> BgRole.PILL_CAUTION
                    pal.idleBg -> BgRole.PILL_IDLE
                    else -> BgRole.NONE
                }
            }
            else -> BgRole.NONE
        }
    }

    private fun isFgStale(v: View, cached: FgRole, pal: ThemePalette): Boolean {
        val expected = resolveFgColor(cached, pal) ?: return false
        return when (v) {
            is TextView -> v.currentTextColor != expected
            is LinearProgressIndicator -> (v.indicatorColor.firstOrNull() ?: expected) != expected
            else -> false
        }
    }

    private fun detectFgRole(v: View, pal: ThemePalette): FgRole {
        if (v is ImageView) {
            if (v.id == R.id.btnBack) return FgRole.PRIMARY
            val tint = v.imageTintList?.defaultColor
            if (tint != null) {
                return matchColorRole(tint, pal)
            }
            return FgRole.NONE
        }
        if (v is LinearProgressIndicator) {
            val ind = v.indicatorColor.firstOrNull() ?: return FgRole.NONE
            return matchColorRole(ind, pal)
        }
        if (v is TextView) {
            if (v is MaterialButton) {
                val bgRole = v.getTag(R.id.tag_theme_bg_role) as? BgRole
                if (bgRole == BgRole.BTN_PRIMARY || bgRole == BgRole.BTN_DANGER) {
                    return FgRole.NONE // White text stays white
                }
            }
            val c = v.currentTextColor
            return matchColorRole(c, pal)
        }
        return FgRole.NONE
    }

    private fun matchColorRole(color: Int, pal: ThemePalette): FgRole = when (color) {
        pal.textPrimary -> FgRole.TEXT_PRIMARY
        pal.textSecondary -> FgRole.TEXT_SECONDARY
        pal.primary -> FgRole.PRIMARY
        pal.onPrimaryContainer -> FgRole.ON_PRIMARY_CONTAINER
        pal.ok -> FgRole.OK
        pal.warn -> FgRole.WARN
        pal.caution -> FgRole.CAUTION
        pal.muted -> FgRole.MUTED
        pal.navSelected -> FgRole.NAV_SELECTED
        pal.navNormal -> FgRole.NAV_NORMAL
        else -> FgRole.NONE
    }

    private fun resolveFgColor(role: FgRole, pal: ThemePalette): Int? = when (role) {
        FgRole.TEXT_PRIMARY -> pal.textPrimary
        FgRole.TEXT_SECONDARY -> pal.textSecondary
        FgRole.PRIMARY -> pal.primary
        FgRole.ON_PRIMARY_CONTAINER -> pal.onPrimaryContainer
        FgRole.OK -> pal.ok
        FgRole.WARN -> pal.warn
        FgRole.CAUTION -> pal.caution
        FgRole.MUTED -> pal.muted
        FgRole.NAV_SELECTED -> pal.navSelected
        FgRole.NAV_NORMAL -> pal.navNormal
        FgRole.NONE -> null
    }

    private fun applyView(v: View, pal: ThemePalette) {
        val density = v.resources.displayMetrics.density
        val stroke1dp = (1f * density).roundToInt().coerceAtLeast(1)
        val bgRole = (v.getTag(R.id.tag_theme_bg_role) as? BgRole) ?: BgRole.NONE
        val fgRole = (v.getTag(R.id.tag_theme_fg_role) as? FgRole) ?: FgRole.NONE

        // Background & widget surface styling
        when (bgRole) {
            BgRole.BG -> v.setBackgroundColor(pal.bg)
            BgRole.SURFACE -> v.setBackgroundColor(pal.surface)
            BgRole.DIVIDER -> v.setBackgroundColor(pal.divider)
            BgRole.GUIDE_RAIL -> v.setBackgroundColor(pal.guideRail)
            BgRole.CARD -> (v.background?.mutate() as? GradientDrawable)?.apply {
                setColor(pal.surface)
                setStroke(stroke1dp, pal.divider)
            }
            BgRole.METRIC_TILE -> (v.background?.mutate() as? GradientDrawable)?.apply {
                setColor(pal.surfaceSubtle)
            }
            BgRole.CODE_BOX -> (v.background?.mutate() as? GradientDrawable)?.apply {
                setColor(pal.surfaceSubtle)
                setStroke(stroke1dp, pal.divider)
            }
            BgRole.BOTTOM_NAV -> (v.background?.mutate() as? LayerDrawable)?.apply {
                (getDrawable(0) as? GradientDrawable)?.setColor(pal.divider)
                (getDrawable(1) as? GradientDrawable)?.setColor(pal.surface)
            }
            BgRole.BACK_BTN -> (v.background?.mutate() as? RippleDrawable)?.apply {
                setColor(ColorStateList.valueOf(pal.divider))
                if (numberOfLayers > 0) {
                    (getDrawable(0)?.mutate() as? GradientDrawable)?.setColor(pal.idleBg)
                }
                invalidateSelf()
            }
            BgRole.NAV_INDICATOR -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.navIndicator)
            BgRole.PILL_OK -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.okBg)
            BgRole.PILL_BAD -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.warnBg)
            BgRole.BANNER_WARN -> (v.background?.mutate() as? GradientDrawable)?.apply {
                setColor(pal.warnBg)
                setStroke(stroke1dp, pal.warnBorder)
            }
            BgRole.PILL_CAUTION -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.cautionBg)
            BgRole.PILL_IDLE -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.idleBg)
            BgRole.PILL_INFO -> (v.background?.mutate() as? GradientDrawable)?.setColor(pal.infoBg)
            BgRole.BTN_SOFT -> (v as? MaterialButton)?.apply {
                backgroundTintList = ColorStateList.valueOf(pal.surfaceSubtle)
                strokeColor = ColorStateList.valueOf(pal.divider)
                setTextColor(pal.textPrimary)
            }
            BgRole.BTN_TONAL -> (v as? MaterialButton)?.apply {
                backgroundTintList = ColorStateList.valueOf(pal.primaryContainer)
                setTextColor(pal.onPrimaryContainer)
            }
            BgRole.BTN_LINK -> (v as? MaterialButton)?.apply {
                setTextColor(pal.primary)
                rippleColor = ColorStateList.valueOf((pal.primary and 0x00FFFFFF) or 0x26000000)
            }
            BgRole.BTN_PRIMARY -> (v as? MaterialButton)?.apply {
                backgroundTintList = ColorStateList.valueOf(pal.buttonPrimary)
            }
            BgRole.BTN_DANGER -> (v as? MaterialButton)?.apply {
                backgroundTintList = ColorStateList.valueOf(pal.buttonDanger)
            }
            BgRole.NONE -> Unit
        }
        // Keep cached bg hash in sync after mutate()
        v.setTag(R.id.tag_theme_bg_hash, System.identityHashCode(v.background))

        // Widget-specific controls
        when (v) {
            is MaterialSwitch -> {
                v.setTextColor(pal.textPrimary)
                val thumbChecked = if (pal.isDark) pal.bg else Color.WHITE
                v.thumbTintList = ColorStateList(
                    arrayOf(CHECKED_STATE, DEFAULT_STATE),
                    intArrayOf(thumbChecked, pal.textSecondary)
                )
                v.trackTintList = ColorStateList(
                    arrayOf(CHECKED_STATE, DEFAULT_STATE),
                    intArrayOf(pal.primary, pal.surfaceSubtle)
                )
                v.trackDecorationTintList = ColorStateList(
                    arrayOf(CHECKED_STATE, DEFAULT_STATE),
                    intArrayOf(pal.primary, pal.guideRail)
                )
            }
            is RadioButton -> {
                v.setTextColor(pal.textPrimary)
                v.buttonTintList = ColorStateList(
                    arrayOf(CHECKED_STATE, DEFAULT_STATE),
                    intArrayOf(pal.primary, pal.textSecondary)
                )
            }
            is CheckBox -> {
                v.setTextColor(pal.textPrimary)
                v.buttonTintList = ColorStateList(
                    arrayOf(CHECKED_STATE, DEFAULT_STATE),
                    intArrayOf(pal.primary, pal.textSecondary)
                )
            }
            is SeekBar -> {
                v.thumbTintList = ColorStateList.valueOf(pal.primary)
                v.progressTintList = ColorStateList.valueOf(pal.primary)
                v.progressBackgroundTintList = ColorStateList.valueOf(pal.divider)
            }
            is LinearProgressIndicator -> {
                v.trackColor = pal.progressTrack
                resolveFgColor(fgRole, pal)?.let { v.setIndicatorColor(it) }
            }
            is ImageView -> {
                resolveFgColor(fgRole, pal)?.let {
                    v.imageTintList = ColorStateList.valueOf(it)
                }
            }
            is TextView -> {
                if (bgRole != BgRole.BTN_SOFT && bgRole != BgRole.BTN_TONAL && bgRole != BgRole.BTN_LINK) {
                    resolveFgColor(fgRole, pal)?.let { v.setTextColor(it) }
                }
                if (v is EditText) {
                    v.setHintTextColor(pal.textSecondary)
                }
            }
        }
    }
}
