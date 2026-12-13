package com.haos.ctl

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * In-place typography manager: applies bundled Noto Sans SC (400/500/600/700)
 * or system typeface with exact API 28+ weights, plus live font scaling (80%-140%)
 * without destroying/recreating Activities.
 */
object TypographyApplier {

    private val bundledCache = ConcurrentHashMap<Int, Typeface>()
    private val systemCache = ConcurrentHashMap<Int, Typeface>()

    /** Snaps any raw weight value into the 4-tier hierarchy: 400 / 500 / 600 / 700. */
    fun snapWeight(weight: Int): Int = when {
        weight >= 650 -> 700
        weight >= 550 -> 600
        weight >= 450 -> 500
        else -> 400
    }

    /** Returns the cached typeface for [weight] in either bundled Noto Sans SC or system font mode. */
    fun typefaceFor(context: Context, weight: Int, followSystem: Boolean): Typeface {
        val w = snapWeight(weight)
        return if (followSystem) {
            systemCache.getOrPut(w) {
                Typeface.create(Typeface.DEFAULT, w, false)
            }
        } else {
            bundledCache.getOrPut(w) {
                val resId = when (w) {
                    700 -> R.font.app_font_700
                    600 -> R.font.app_font_600
                    500 -> R.font.app_font_500
                    else -> R.font.app_font
                }
                runCatching { context.resources.getFont(resId) }
                    .getOrElse { Typeface.create(Typeface.DEFAULT, w, false) }
            }
        }
    }

    /** Explicitly tags a dynamically created TextView and applies current typography. */
    fun styleText(
        tv: TextView,
        weight: Int = 400,
        baseSp: Float? = null,
        monospace: Boolean = false
    ) {
        val w = snapWeight(weight)
        tv.setTag(R.id.tag_typo_weight, w)
        tv.setTag(R.id.tag_typo_mono, monospace)
        if (baseSp != null) {
            tv.setTag(R.id.tag_typo_base_sp, baseSp)
        }
        val ctx = tv.context
        applyToTextView(
            tv = tv,
            context = ctx,
            followSystem = UiPrefs.followSystemFont(ctx),
            targetScale = UiPrefs.effectiveFontScale(ctx)
        )
    }

    /** Updates a TextView's target weight in-place (e.g. bottom nav selected=500 / unselected=400). */
    fun setWeight(tv: TextView, weight: Int) {
        val w = snapWeight(weight)
        tv.setTag(R.id.tag_typo_weight, w)
        val isMono = (tv.getTag(R.id.tag_typo_mono) as? Boolean) == true
        if (!isMono) {
            val ctx = tv.context
            val follow = UiPrefs.followSystemFont(ctx)
            val tf = typefaceFor(ctx, w, follow)
            if (tv.typeface !== tf) {
                tv.setTypeface(tf, Typeface.NORMAL)
            }
        }
    }

    /** Marks a TextView as monospace so family changes never override its terminal font. */
    fun markMonospace(tv: TextView) {
        tv.setTag(R.id.tag_typo_mono, true)
        tv.setTag(R.id.tag_typo_weight, 400)
        tv.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
    }

    /** Recursively captures baseSp/weight metadata and applies font family + scale in-place. */
    fun applyToTree(
        root: View,
        context: Context = root.context,
        followSystem: Boolean = UiPrefs.followSystemFont(context),
        targetScale: Float = UiPrefs.effectiveFontScale(context)
    ) {
        if (root is TextView) {
            applyToTextView(root, context, followSystem, targetScale)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                applyToTree(root.getChildAt(i), context, followSystem, targetScale)
            }
        }
    }

    private fun applyToTextView(
        tv: TextView,
        context: Context,
        followSystem: Boolean,
        targetScale: Float
    ) {
        // 1. Capture monospace flag once on first sight
        val isMono = (tv.getTag(R.id.tag_typo_mono) as? Boolean) ?: run {
            val detected = tv.typeface == Typeface.MONOSPACE
            tv.setTag(R.id.tag_typo_mono, detected)
            detected
        }

        // 2. Capture semantic weight once on first sight
        val weight = (tv.getTag(R.id.tag_typo_weight) as? Int) ?: run {
            val w = if (isMono) 400 else snapWeight(tv.typeface?.weight ?: 400)
            tv.setTag(R.id.tag_typo_weight, w)
            w
        }

        // 3. Capture unscaled baseSp once on first sight
        val baseSp = (tv.getTag(R.id.tag_typo_base_sp) as? Float) ?: run {
            val sp = deriveBaseSp(tv, context)
            tv.setTag(R.id.tag_typo_base_sp, sp)
            sp
        }

        // 4. Apply exact Typeface without synthetic bold; strip Noto Sans SC tall font metrics padding
        if (isMono) {
            if (tv.typeface != Typeface.MONOSPACE) {
                tv.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
            }
        } else {
            if (tv.includeFontPadding) {
                tv.includeFontPadding = false
            }
            val tf = typefaceFor(context, weight, followSystem)
            if (tv.typeface !== tf) {
                tv.setTypeface(tf, Typeface.NORMAL)
            }
        }

        // 5. Apply target font scale cleanly in px
        val targetPx = baseSp * context.resources.displayMetrics.density * targetScale
        if (targetPx > 1f && abs(tv.textSize - targetPx) > 0.25f) {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx)
        }
    }

    @Suppress("DEPRECATION")
    private fun deriveBaseSp(tv: TextView, context: Context): Float {
        val dm = context.resources.displayMetrics
        val px = tv.textSize
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val derived = TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, px, dm)
            if (derived.isFinite() && derived > 0f) return derived
        }
        val sd = dm.scaledDensity
        return if (sd > 0f) px / sd else 14f
    }
}
