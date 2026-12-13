package com.haos.ctl

import android.os.Bundle
import android.view.View
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

/**
 * Theme, font family (bundled Noto Sans SC vs system), font scale, and dashboard display settings.
 * All changes apply in-place without Activity recreation.
 */
class AppearanceActivity : BaseActivity() {

    private lateinit var rgTheme: RadioGroup
    private lateinit var swFollowFont: MaterialSwitch
    private lateinit var swFollowScale: MaterialSwitch
    private lateinit var sbFontScale: SeekBar
    private lateinit var tvScaleValue: TextView
    private lateinit var cbMemIndicator: MaterialSwitch
    private lateinit var cbPerfMonitor: MaterialSwitch
    private var binding = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_appearance)

        rgTheme = findViewById(R.id.rgTheme)
        swFollowFont = findViewById(R.id.swFollowFont)
        swFollowScale = findViewById(R.id.swFollowScale)
        sbFontScale = findViewById(R.id.sbFontScale)
        tvScaleValue = findViewById(R.id.tvScaleValue)
        cbMemIndicator = findViewById(R.id.cbMemIndicator)
        cbPerfMonitor = findViewById(R.id.cbPerfMonitor)

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        when (UiPrefs.themeMode(this)) {
            UiPrefs.THEME_LIGHT -> rgTheme.check(R.id.rbThemeLight)
            UiPrefs.THEME_DARK -> rgTheme.check(R.id.rbThemeDark)
            else -> rgTheme.check(R.id.rbThemeSystem)
        }
        swFollowFont.isChecked = UiPrefs.followSystemFont(this)
        swFollowScale.isChecked = UiPrefs.followSystemFontScale(this)
        cbMemIndicator.isChecked = UiPrefs.showMemoryIndicator(this)
        cbPerfMonitor.isChecked = UiPrefs.showPerfMonitor(this)
        updateScaleUi()
        binding = false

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
                // Live in-place scaling while dragging — zero recreation, zero flicker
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

        cbPerfMonitor.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setShowPerfMonitor(this, checked)
        }
    }

    private fun updateScaleUi() {
        val follow = swFollowScale.isChecked
        sbFontScale.isEnabled = !follow
        val scale = if (follow) systemFontScale() else UiPrefs.fontScale(this)
        val percent = (scale * 100).roundToInt()
        tvScaleValue.text = if (follow) "跟随系统（$percent%）" else "$percent%"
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
