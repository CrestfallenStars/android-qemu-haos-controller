package com.haos.ctl

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import kotlin.math.roundToInt

/**
 * Standardized notification banner supporting ERROR, INFO, and SUCCESS semantic styles,
 * optional compact inline mode, dismiss control, and optional action button.
 */
class NoticeBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Style { ERROR, INFO, SUCCESS }

    data class Spec(
        val style: Style,
        val title: CharSequence,
        val body: CharSequence? = null,
        val compact: Boolean = false,
        val dismissible: Boolean = !compact,
        val dismissContentDescription: CharSequence? = null,
        val selectableBody: Boolean = !compact,
        val showIcon: Boolean = true,
        val actionText: CharSequence? = null,
        val onDismiss: (() -> Unit)? = null,
        val onAction: (() -> Unit)? = null
    )

    private val ivIcon: ImageView
    private val tvTitle: TextView
    private val tvBody: TextView
    private val btnDismiss: ImageButton
    private val btnAction: MaterialButton

    private var currentStyle: Style = Style.ERROR
    private var currentCompact: Boolean = false

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_notice_banner, this, true)
        ivIcon = findViewById(R.id.ivNoticeIcon)
        tvTitle = findViewById(R.id.tvNoticeTitle)
        tvBody = findViewById(R.id.tvNoticeBody)
        btnDismiss = findViewById(R.id.btnNoticeDismiss)
        btnAction = findViewById(R.id.btnNoticeAction)

        applyPalette(resolvePalette())
    }

    /** Binds notification content and semantic style, then shows the banner. */
    fun bind(spec: Spec, palette: ThemePalette? = null) {
        currentStyle = spec.style
        currentCompact = spec.compact

        if (spec.compact) {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setIconSizeDp(18)
            TypographyApplier.styleText(tvTitle, weight = 600, baseSp = 13f)
        } else {
            setPadding(dp(14), dp(14), dp(12), dp(14))
            setIconSizeDp(22)
            TypographyApplier.styleText(tvTitle, weight = 600, baseSp = 14.5f)
        }
        TypographyApplier.styleText(tvBody, weight = 400, baseSp = 12f)

        ivIcon.visibility = if (spec.showIcon) View.VISIBLE else View.GONE
        tvTitle.text = spec.title

        if (!spec.body.isNullOrBlank()) {
            tvBody.text = spec.body
            tvBody.setTextIsSelectable(spec.selectableBody)
            tvBody.visibility = View.VISIBLE
        } else {
            tvBody.text = ""
            tvBody.visibility = View.GONE
        }

        if (spec.dismissible) {
            btnDismiss.visibility = View.VISIBLE
            btnDismiss.contentDescription = spec.dismissContentDescription
                ?: context.getString(R.string.dash_notice_dismiss_cd)
            btnDismiss.setOnClickListener {
                spec.onDismiss?.invoke() ?: hide()
            }
        } else {
            btnDismiss.setOnClickListener(null)
            btnDismiss.visibility = View.GONE
        }

        if (!spec.actionText.isNullOrBlank()) {
            btnAction.text = spec.actionText
            btnAction.visibility = View.VISIBLE
            btnAction.setOnClickListener { spec.onAction?.invoke() }
        } else {
            btnAction.setOnClickListener(null)
            btnAction.visibility = View.GONE
        }

        applyPalette(palette ?: resolvePalette())
        visibility = View.VISIBLE
    }

    /** Updates banner colors in-place for the given [ThemePalette]. */
    fun applyPalette(pal: ThemePalette) {
        val density = resources.displayMetrics.density
        val cornerRadius = (if (currentCompact) 10f else 14f) * density
        val strokePx = (1f * density).roundToInt().coerceAtLeast(1)

        val bg = (background as? GradientDrawable)?.mutate() as? GradientDrawable
            ?: GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }
        bg.cornerRadius = cornerRadius

        when (currentStyle) {
            Style.ERROR -> {
                bg.setColor(pal.warnBg)
                bg.setStroke(strokePx, pal.warnBorder)
                tvTitle.setTextColor(pal.warn)
                tvBody.setTextColor(pal.warn)
                btnDismiss.imageTintList = ColorStateList.valueOf(pal.warn)
                ivIcon.setImageResource(R.drawable.ic_notice_error)
                ivIcon.imageTintList = null
                btnAction.backgroundTintList = ColorStateList.valueOf(pal.buttonDanger)
                btnAction.setTextColor(Color.WHITE)
            }
            Style.INFO -> {
                bg.setColor(pal.infoBg)
                bg.setStroke(strokePx, pal.infoBorder)
                tvTitle.setTextColor(pal.primary)
                tvBody.setTextColor(pal.onPrimaryContainer)
                btnDismiss.imageTintList = ColorStateList.valueOf(pal.primary)
                ivIcon.setImageResource(R.drawable.ic_notice_info)
                ivIcon.imageTintList = ColorStateList.valueOf(pal.primary)
                btnAction.backgroundTintList = ColorStateList.valueOf(pal.buttonPrimary)
                btnAction.setTextColor(Color.WHITE)
            }
            Style.SUCCESS -> {
                bg.setColor(pal.okBg)
                bg.setStroke(strokePx, pal.okBorder)
                tvTitle.setTextColor(pal.ok)
                tvBody.setTextColor(pal.ok)
                btnDismiss.imageTintList = ColorStateList.valueOf(pal.ok)
                ivIcon.setImageResource(R.drawable.ic_notice_success)
                ivIcon.imageTintList = null
                btnAction.backgroundTintList = ColorStateList.valueOf(pal.ok)
                btnAction.setTextColor(Color.WHITE)
            }
        }
        background = bg
    }

    /** Hides the banner. */
    fun hide() {
        visibility = View.GONE
    }

    private fun resolvePalette(): ThemePalette =
        (context as? BaseActivity)?.activePalette()
            ?: ThemePalette.forMode(context, UiPrefs.isDarkEffective(context))

    private fun setIconSizeDp(sizeDp: Int) {
        val px = dp(sizeDp)
        val lp = ivIcon.layoutParams as? LayoutParams ?: return
        if (lp.width != px || lp.height != px) {
            lp.width = px
            lp.height = px
            ivIcon.layoutParams = lp
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()
}
