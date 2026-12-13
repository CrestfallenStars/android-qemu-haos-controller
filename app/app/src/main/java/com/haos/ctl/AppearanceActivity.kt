package com.haos.ctl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import java.util.Collections
import kotlin.math.roundToInt

/**
 * Theme, font family (bundled Noto Sans SC vs system), font scale, and dashboard
 * card ordering / visibility / performance chart customization.
 * All changes apply in-place without Activity recreation.
 */
class AppearanceActivity : BaseActivity() {

    private data class CardItem(
        val id: String,
        val title: String,
        val subtitle: String,
        val required: Boolean,
        var visible: Boolean
    )

    private lateinit var tgLanguage: MaterialButtonToggleGroup
    private lateinit var rgTheme: RadioGroup
    private lateinit var swFollowFont: MaterialSwitch
    private lateinit var swFollowScale: MaterialSwitch
    private lateinit var sbFontScale: SeekBar
    private lateinit var tvScaleValue: TextView
    private lateinit var rvDashboardCards: RecyclerView
    private lateinit var cbMemIndicator: MaterialSwitch
    private lateinit var llPerfMonitorSettings: View
    private lateinit var tvChartXStepValue: TextView
    private lateinit var swChartBars: MaterialSwitch
    private lateinit var swChartCpu: MaterialSwitch
    private lateinit var swChartQemuMem: MaterialSwitch
    private lateinit var swChartHostMem: MaterialSwitch
    private lateinit var swChartSwapPressure: MaterialSwitch
    private lateinit var swChartServiceHealth: MaterialSwitch
    private lateinit var swChartLogActivity: MaterialSwitch
    private lateinit var swChartStorage: MaterialSwitch

    private val cardItems = mutableListOf<CardItem>()
    private lateinit var cardAdapter: CardOrderAdapter
    private lateinit var touchHelper: ItemTouchHelper
    private var perfSettingsAnimator: ValueAnimator? = null
    private var perfSettingsExpanded = true
    private var binding = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_appearance)

        tgLanguage = findViewById(R.id.tgLanguage)
        rgTheme = findViewById(R.id.rgTheme)
        swFollowFont = findViewById(R.id.swFollowFont)
        swFollowScale = findViewById(R.id.swFollowScale)
        sbFontScale = findViewById(R.id.sbFontScale)
        tvScaleValue = findViewById(R.id.tvScaleValue)
        rvDashboardCards = findViewById(R.id.rvDashboardCards)
        cbMemIndicator = findViewById(R.id.cbMemIndicator)
        llPerfMonitorSettings = findViewById(R.id.llPerfMonitorSettings)
        tvChartXStepValue = findViewById(R.id.tvChartXStepValue)
        swChartBars = findViewById(R.id.swChartBars)
        swChartCpu = findViewById(R.id.swChartCpu)
        swChartQemuMem = findViewById(R.id.swChartQemuMem)
        swChartHostMem = findViewById(R.id.swChartHostMem)
        swChartSwapPressure = findViewById(R.id.swChartSwapPressure)
        swChartServiceHealth = findViewById(R.id.swChartServiceHealth)
        swChartLogActivity = findViewById(R.id.swChartLogActivity)
        swChartStorage = findViewById(R.id.swChartStorage)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnResetDashboardCards).setOnClickListener {
            UiPrefs.resetDashboardLayout(this)
            reloadCardItems()
            setPerfSettingsVisible(true, animate = true)
        }
        findViewById<View>(R.id.rowChartXStep).setOnClickListener { pickChartXStep() }

        when (UiPrefs.language(this)) {
            UiPrefs.LANG_EN -> tgLanguage.check(R.id.btnLangEn)
            UiPrefs.LANG_ZH -> tgLanguage.check(R.id.btnLangZh)
            else -> tgLanguage.check(R.id.btnLangSystem)
        }
        when (UiPrefs.themeMode(this)) {
            UiPrefs.THEME_LIGHT -> rgTheme.check(R.id.rbThemeLight)
            UiPrefs.THEME_DARK -> rgTheme.check(R.id.rbThemeDark)
            else -> rgTheme.check(R.id.rbThemeSystem)
        }
        swFollowFont.isChecked = UiPrefs.followSystemFont(this)
        swFollowScale.isChecked = UiPrefs.followSystemFontScale(this)
        cbMemIndicator.isChecked = UiPrefs.showMemoryIndicator(this)
        swChartBars.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_BARS)
        swChartCpu.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_CPU)
        swChartQemuMem.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_QEMU_MEM)
        swChartHostMem.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_HOST_MEM)
        swChartSwapPressure.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_SWAP_PRESSURE)
        swChartServiceHealth.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_SERVICE_HEALTH)
        swChartLogActivity.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_LOG_ACTIVITY)
        swChartStorage.isChecked = UiPrefs.isPerfChartEnabled(this, UiPrefs.CHART_STORAGE)
        tvChartXStepValue.text = xStepShortLabel(UiPrefs.perfChartXScale(this).stepSec)
        updateScaleUi()
        setupCardOrderList()
        setPerfSettingsVisible(UiPrefs.isDashboardCardVisible(this, UiPrefs.CARD_PERF), animate = false)
        binding = false

        tgLanguage.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (binding || !isChecked) return@addOnButtonCheckedListener
            val target = when (checkedId) {
                R.id.btnLangEn -> UiPrefs.LANG_EN
                R.id.btnLangZh -> UiPrefs.LANG_ZH
                else -> UiPrefs.LANG_SYSTEM
            }
            if (target != UiPrefs.language(this)) {
                UiPrefs.setLanguage(this, target)
                recreate()
            }
        }

        rgTheme.setOnCheckedChangeListener { _, checkedId ->
            if (binding) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.rbThemeLight -> UiPrefs.THEME_LIGHT
                R.id.rbThemeDark -> UiPrefs.THEME_DARK
                else -> UiPrefs.THEME_SYSTEM
            }
            switchThemeModeInPlace(mode)
        }

        swFollowFont.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setFollowSystemFont(this, checked)
            applyTypographyInPlace(animate = true)
        }

        swFollowScale.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (!checked && !UiPrefs.hasCustomFontScale(this)) {
                UiPrefs.setFontScale(this, systemFontScale())
            }
            UiPrefs.setFollowSystemFontScale(this, checked)
            updateScaleUi()
            applyTypographyInPlace(animate = true)
        }

        sbFontScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val scale = progressToScale(progress)
                tvScaleValue.text = "${(scale * 100).roundToInt()}%"
                applyTypographyInPlace(animate = false, overrideScale = scale)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (binding) return
                val scale = progressToScale(seekBar?.progress ?: 4)
                UiPrefs.setFontScale(this@AppearanceActivity, scale)
                applyTypographyInPlace(animate = false, overrideScale = scale)
            }
        })

        cbMemIndicator.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setShowMemoryIndicator(this, checked)
        }

        bindChartToggle(swChartBars, UiPrefs.CHART_BARS)
        bindChartToggle(swChartCpu, UiPrefs.CHART_CPU)
        bindChartToggle(swChartQemuMem, UiPrefs.CHART_QEMU_MEM)
        bindChartToggle(swChartHostMem, UiPrefs.CHART_HOST_MEM)
        bindChartToggle(swChartSwapPressure, UiPrefs.CHART_SWAP_PRESSURE)
        bindChartToggle(swChartServiceHealth, UiPrefs.CHART_SERVICE_HEALTH)
        bindChartToggle(swChartLogActivity, UiPrefs.CHART_LOG_ACTIVITY)
        bindChartToggle(swChartStorage, UiPrefs.CHART_STORAGE)
    }

    override fun onDestroy() {
        perfSettingsAnimator?.cancel()
        perfSettingsAnimator = null
        super.onDestroy()
    }

    private fun xStepLabel(stepSec: Int): String = when (stepSec) {
        10 -> getString(R.string.app_x_step_10)
        60 -> getString(R.string.app_x_step_60)
        120 -> getString(R.string.app_x_step_120)
        else -> getString(R.string.app_x_step_30)
    }

    private fun xStepShortLabel(stepSec: Int): String = when (stepSec) {
        10 -> getString(R.string.app_x_step_10_short)
        60 -> getString(R.string.app_x_step_60_short)
        120 -> getString(R.string.app_x_step_120_short)
        else -> getString(R.string.app_x_step_30_short)
    }

    private fun pickChartXStep() {
        val scales = UiPrefs.CHART_X_SCALES
        val current = UiPrefs.perfChartXScale(this)
        val checked = scales.indexOfFirst { it.stepSec == current.stepSec }.coerceAtLeast(0)
        val labels = scales.map { xStepLabel(it.stepSec) }.toTypedArray()
        alertDialogBuilder()
            .setTitle(getString(R.string.app_lbl_x_step))
            .setSingleChoiceItems(labels, checked) { dlg, which ->
                val chosen = scales[which]
                UiPrefs.setPerfChartXStepSec(this, chosen.stepSec)
                tvChartXStepValue.text = xStepShortLabel(chosen.stepSec)
                dlg.dismiss()
            }
            .setNegativeButton(getString(R.string.common_cancel), null)
            .show()
    }

    private fun setPerfSettingsVisible(visible: Boolean, animate: Boolean) {
        perfSettingsExpanded = visible
        perfSettingsAnimator?.cancel()
        perfSettingsAnimator = null

        if (!animate) {
            llPerfMonitorSettings.visibility = if (visible) View.VISIBLE else View.GONE
            llPerfMonitorSettings.alpha = 1f
            llPerfMonitorSettings.layoutParams = llPerfMonitorSettings.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            return
        }

        val parentW = (llPerfMonitorSettings.parent as? View)?.let { it.width - it.paddingStart - it.paddingEnd }
            ?.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - (64 * resources.displayMetrics.density).toInt())
        llPerfMonitorSettings.measure(
            View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val fullH = llPerfMonitorSettings.measuredHeight.coerceAtLeast(1)
        val startH = if (llPerfMonitorSettings.visibility == View.VISIBLE) llPerfMonitorSettings.height else 0
        val endH = if (visible) fullH else 0

        if (visible && llPerfMonitorSettings.visibility != View.VISIBLE) {
            llPerfMonitorSettings.layoutParams = llPerfMonitorSettings.layoutParams.apply { height = 0 }
            llPerfMonitorSettings.alpha = 0f
            llPerfMonitorSettings.visibility = View.VISIBLE
        }
        if (startH == endH) {
            if (!visible) llPerfMonitorSettings.visibility = View.GONE
            llPerfMonitorSettings.alpha = 1f
            llPerfMonitorSettings.layoutParams = llPerfMonitorSettings.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            return
        }

        perfSettingsAnimator = ValueAnimator.ofInt(startH, endH).apply {
            duration = 220L
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                llPerfMonitorSettings.layoutParams = llPerfMonitorSettings.layoutParams.apply { height = h }
                llPerfMonitorSettings.alpha = (h.toFloat() / fullH).coerceIn(0f, 1f)
                llPerfMonitorSettings.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (!perfSettingsExpanded) {
                        llPerfMonitorSettings.visibility = View.GONE
                    }
                    llPerfMonitorSettings.alpha = 1f
                    llPerfMonitorSettings.layoutParams = llPerfMonitorSettings.layoutParams.apply {
                        height = ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                    llPerfMonitorSettings.requestLayout()
                }
            })
            start()
        }
    }

    private fun bindChartToggle(sw: MaterialSwitch, chartId: String) {
        sw.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setPerfChartEnabled(this, chartId, checked)
        }
    }

    private fun setupCardOrderList() {
        cardAdapter = CardOrderAdapter()
        rvDashboardCards.layoutManager = LinearLayoutManager(this)
        rvDashboardCards.adapter = cardAdapter
        touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            override fun isLongPressDragEnabled(): Boolean = true

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.adapterPosition
                val to = target.adapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                Collections.swap(cardItems, from, to)
                cardAdapter.notifyItemMoved(from, to)
                UiPrefs.setDashboardCardOrder(this@AppearanceActivity, cardItems.map { it.id })
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    rvDashboardCards.parent?.requestDisallowInterceptTouchEvent(true)
                    viewHolder.itemView.animate().scaleX(1.02f).scaleY(1.02f).alpha(0.92f).setDuration(120).start()
                    viewHolder.itemView.elevation = 6f * resources.displayMetrics.density
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                rvDashboardCards.parent?.requestDisallowInterceptTouchEvent(false)
                viewHolder.itemView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
                viewHolder.itemView.elevation = 0f
                UiPrefs.setDashboardCardOrder(this@AppearanceActivity, cardItems.map { it.id })
            }
        })
        touchHelper.attachToRecyclerView(rvDashboardCards)
        reloadCardItems()
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun reloadCardItems() {
        cardItems.clear()
        for (id in UiPrefs.dashboardCardOrder(this)) {
            val (title, sub, req) = when (id) {
                UiPrefs.CARD_CONTROL -> Triple(
                    getString(R.string.app_card_control_title),
                    getString(R.string.app_card_control_sub),
                    true
                )
                UiPrefs.CARD_STATUS -> Triple(
                    getString(R.string.app_card_status_title),
                    getString(R.string.app_card_status_sub),
                    false
                )
                UiPrefs.CARD_PHONE -> Triple(
                    getString(R.string.app_card_phone_title),
                    getString(R.string.app_card_phone_sub),
                    false
                )
                else -> Triple(
                    getString(R.string.app_card_perf_title),
                    getString(R.string.app_card_perf_sub),
                    false
                )
            }
            cardItems.add(
                CardItem(
                    id = id,
                    title = title,
                    subtitle = sub,
                    required = req,
                    visible = UiPrefs.isDashboardCardVisible(this, id)
                )
            )
        }
        cardAdapter.notifyDataSetChanged()
    }

    private inner class CardOrderVH(v: View) : RecyclerView.ViewHolder(v) {
        val handle: ImageView = v.findViewById(R.id.ivDragHandle)
        val title: TextView = v.findViewById(R.id.tvCardPrefTitle)
        val sub: TextView = v.findViewById(R.id.tvCardPrefSub)
        val requiredBadge: TextView = v.findViewById(R.id.tvCardPrefRequired)
        val toggle: MaterialSwitch = v.findViewById(R.id.swCardPrefVisible)
    }

    private inner class CardOrderAdapter : RecyclerView.Adapter<CardOrderVH>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardOrderVH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_dashboard_card_pref, parent, false)
            return CardOrderVH(v)
        }

        override fun getItemCount(): Int = cardItems.size

        @SuppressLint("ClickableViewAccessibility")
        override fun onBindViewHolder(holder: CardOrderVH, position: Int) {
            val item = cardItems[position]
            holder.title.text = item.title
            holder.sub.text = item.subtitle
            holder.handle.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    rvDashboardCards.parent?.requestDisallowInterceptTouchEvent(true)
                    touchHelper.startDrag(holder)
                }
                false
            }
            if (item.required) {
                holder.requiredBadge.visibility = View.VISIBLE
                holder.toggle.visibility = View.GONE
                holder.toggle.setOnCheckedChangeListener(null)
            } else {
                holder.requiredBadge.visibility = View.GONE
                holder.toggle.visibility = View.VISIBLE
                holder.toggle.setOnCheckedChangeListener(null)
                holder.toggle.isChecked = item.visible
                holder.toggle.setOnCheckedChangeListener { _, checked ->
                    item.visible = checked
                    UiPrefs.setDashboardCardVisible(this@AppearanceActivity, item.id, checked)
                    if (item.id == UiPrefs.CARD_PERF) {
                        setPerfSettingsVisible(checked, animate = true)
                    }
                }
            }
            // Ensure dynamically bound RecyclerView rows follow active theme & typography immediately
            ThemeApplier.applyToTree(
                holder.itemView,
                activePalette(),
                refPalette = ThemePalette.forMode(this@AppearanceActivity, dark = false)
            )
            TypographyApplier.applyToTree(holder.itemView, this@AppearanceActivity)
        }
    }

    private fun updateScaleUi() {
        val follow = swFollowScale.isChecked
        sbFontScale.isEnabled = !follow
        val scale = if (follow) systemFontScale() else UiPrefs.fontScale(this)
        val percent = (scale * 100).roundToInt()
        tvScaleValue.text = if (follow) getString(R.string.app_scale_follow, percent) else "$percent%"
        sbFontScale.progress = scaleToProgress(scale)
    }

    private fun systemFontScale(): Float =
        applicationContext.resources.configuration.fontScale

    private fun progressToScale(progress: Int): Float {
        val step = (UiPrefs.MAX_FONT_SCALE - UiPrefs.MIN_FONT_SCALE) / 12f
        return UiPrefs.MIN_FONT_SCALE + progress * step
    }

    private fun scaleToProgress(scale: Float): Int {
        val step = (UiPrefs.MAX_FONT_SCALE - UiPrefs.MIN_FONT_SCALE) / 12f
        return ((scale - UiPrefs.MIN_FONT_SCALE) / step).roundToInt().coerceIn(0, 12)
    }
}
