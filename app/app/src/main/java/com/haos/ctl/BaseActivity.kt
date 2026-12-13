package com.haos.ctl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.interpolator.view.animation.FastOutSlowInInterpolator

/**
 * Base activity implementing single-window, zero-recreation live typography and
 * theme transitions (in-place updates, zero bitmap overlays).
 */
open class BaseActivity : AppCompatActivity() {

    private var appliedFontGeneration = -1
    private var appliedDarkMode = false
    private var currentPalette: ThemePalette? = null
    private var refPalette: ThemePalette? = null
    private var themedResContext: Context? = null
    private var themeAnimator: ValueAnimator? = null

    private val fragmentLifecycleSync = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(
            fm: FragmentManager,
            f: Fragment,
            v: View,
            savedInstanceState: Bundle?
        ) {
            TypographyApplier.applyToTree(v, this@BaseActivity)
            val cur = currentPalette ?: return
            val ref = refPalette ?: cur
            ThemeApplier.applyToTree(v, cur, refPalette = ref)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        val context = if (UiPrefs.followSystemFontScale(newBase)) {
            newBase
        } else {
            val config = Configuration(newBase.resources.configuration)
            config.fontScale = UiPrefs.fontScale(newBase)
            newBase.createConfigurationContext(config)
        }
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedFontGeneration = UiPrefs.fontGeneration(this)
        setTheme(if (UiPrefs.useCustomFont(this)) R.style.AppTheme_CustomFont else R.style.AppTheme)
        super.onCreate(savedInstanceState)

        appliedDarkMode = UiPrefs.isDarkEffective(this, resources.configuration)
        rebuildThemedResContext(appliedDarkMode)
        val initial = ThemePalette.forMode(this, appliedDarkMode)
        currentPalette = initial
        refPalette = initial
        ThemeApplier.applyWindow(this, initial, finalLightBars = !appliedDarkMode)

        supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentLifecycleSync, true)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        val content = contentRoot() ?: return
        TypographyApplier.applyToTree(content, this)
        val pal = currentPalette ?: return
        ThemeApplier.applyToTree(content, pal, refPalette = pal)
    }

    override fun onResume() {
        super.onResume()
        val generation = UiPrefs.fontGeneration(this)
        if (generation != appliedFontGeneration) {
            appliedFontGeneration = generation
            applyTypographyInPlace(animate = false)
        }
        val targetDark = UiPrefs.isDarkEffective(this)
        if (targetDark != appliedDarkMode) {
            applyThemeInPlace(targetDark, animate = false)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val targetDark = UiPrefs.isDarkEffective(this, newConfig)
        if (targetDark != appliedDarkMode) {
            // Animate when in foreground (RESUMED); apply immediately when in background
            val isResumed = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            applyThemeInPlace(targetDark, animate = isResumed)
        }
    }

    override fun onDestroy() {
        themeAnimator?.cancel()
        themeAnimator = null
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(fragmentLifecycleSync)
        super.onDestroy()
    }

    /** Returns the latest active [ThemePalette] for dynamic view styling. */
    fun activePalette(): ThemePalette =
        currentPalette ?: ThemePalette.forMode(this, UiPrefs.isDarkEffective(this))

    /** Updates bundled vs system font family and/or scale in-place with zero Activity recreation. */
    fun applyTypographyInPlace(
        animate: Boolean = true,
        overrideScale: Float? = null
    ) {
        appliedFontGeneration = UiPrefs.fontGeneration(this)
        val content = contentRoot() ?: return
        val followFont = UiPrefs.followSystemFont(this)
        val scale = overrideScale ?: UiPrefs.effectiveFontScale(this)
        if (animate && content is ViewGroup) {
            val tr = ChangeBounds().apply {
                duration = 160L
                interpolator = FastOutSlowInInterpolator()
            }
            TransitionManager.beginDelayedTransition(content, tr)
        }
        TypographyApplier.applyToTree(
            root = content,
            context = this,
            followSystem = followFont,
            targetScale = scale
        )
    }

    /** Switches light/dark/system mode in-place using a 200ms ArgbEvaluator transition. */
    fun switchThemeModeInPlace(mode: String) {
        UiPrefs.setThemeMode(this, mode)
        val targetNightMode = UiPrefs.nightMode(this)
        val targetDark = UiPrefs.isDarkEffective(this)
        if (AppCompatDelegate.getDefaultNightMode() != targetNightMode) {
            AppCompatDelegate.setDefaultNightMode(targetNightMode)
        }
        if (targetDark != appliedDarkMode) {
            applyThemeInPlace(targetDark, animate = true)
        }
    }

    private fun applyThemeInPlace(targetDark: Boolean, animate: Boolean) {
        val content = contentRoot()
        val from = currentPalette ?: ThemePalette.forMode(this, appliedDarkMode)
        val captureRef = refPalette ?: from
        if (content != null) {
            ThemeApplier.captureRoles(content, captureRef)
        }

        val to = ThemePalette.forMode(this, targetDark)
        appliedDarkMode = targetDark
        rebuildThemedResContext(targetDark)

        themeAnimator?.cancel()
        themeAnimator = null

        if (!animate || content == null) {
            currentPalette = to
            refPalette = to
            ThemeApplier.applyWindow(this, to, finalLightBars = !targetDark)
            if (content != null) ThemeApplier.applyToTree(content, to)
            notifyThemeUpdated(to)
            return
        }

        // Switch system bar icon luminance immediately at midpoint/target so icons stay legible
        ThemeApplier.applyWindow(this, from, finalLightBars = !targetDark)

        themeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = THEME_ANIM_MS
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val blended = ThemePalette.lerp(from, to, f)
                currentPalette = blended
                ThemeApplier.applyWindow(this@BaseActivity, blended, finalLightBars = !targetDark)
                ThemeApplier.applyToTree(content, blended)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    currentPalette = to
                    refPalette = to
                    ThemeApplier.applyWindow(this@BaseActivity, to, finalLightBars = !targetDark)
                    ThemeApplier.applyToTree(content, to)
                    notifyThemeUpdated(to)
                }
            })
            start()
        }
    }

    private fun notifyThemeUpdated(palette: ThemePalette) {
        onThemeUpdated(palette)
        for (f in supportFragmentManager.fragments) {
            if (f is ThemeAware && f.isAdded && f.view != null) {
                f.onThemeUpdated(palette)
            }
        }
    }

    /** Subclasses override to re-bind any custom dynamic status colors after theme switch. */
    protected open fun onThemeUpdated(palette: ThemePalette) {}

    private fun rebuildThemedResContext(dark: Boolean) {
        val cfg = Configuration(resources.configuration)
        val nightBits = if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
        themedResContext = createConfigurationContext(cfg)
    }

    /** Resolves a color strictly from the active light/dark mode (immune to frozen config contexts). */
    fun themeColor(resId: Int): Int =
        ContextCompat.getColor(themedResContext ?: this, resId)

    /** Resolves a drawable strictly from the active light/dark mode. */
    fun themeDrawable(resId: Int): Drawable? =
        ContextCompat.getDrawable(themedResContext ?: this, resId)?.mutate()

    /** Creates a Context matching current dark/light mode, font family, and font scale for dialogs. */
    fun themedDialogContext(): Context {
        val cfg = Configuration(resources.configuration)
        val nightBits = if (appliedDarkMode) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
        cfg.fontScale = UiPrefs.effectiveFontScale(this)
        val themeRes = if (UiPrefs.useCustomFont(this)) R.style.AppTheme_CustomFont else R.style.AppTheme
        // Wrap Activity directly so WindowManager retains the Activity window token (fixes BadTokenException).
        return ContextThemeWrapper(this, themeRes).apply {
            applyOverrideConfiguration(cfg)
        }
    }

    /** Creates an AlertDialog.Builder synced to current in-place theme and typography. */
    fun alertDialogBuilder(): AlertDialog.Builder = AlertDialog.Builder(themedDialogContext())

    protected fun contentRoot(): View? = findViewById(android.R.id.content)

    companion object {
        private const val THEME_ANIM_MS = 200L
    }
}

/** Extension so Fragments always create AlertDialogs matching current live theme/typography. */
fun Fragment.alertDialogBuilder(): AlertDialog.Builder =
    (activity as? BaseActivity)?.alertDialogBuilder() ?: AlertDialog.Builder(requireContext())

fun Fragment.themeColor(resId: Int): Int =
    (activity as? BaseActivity)?.themeColor(resId) ?: ContextCompat.getColor(requireContext(), resId)

fun Fragment.themeDrawable(resId: Int): Drawable? =
    (activity as? BaseActivity)?.themeDrawable(resId) ?: ContextCompat.getDrawable(requireContext(), resId)?.mutate()
