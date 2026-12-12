package com.haos.ctl

import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import kotlin.math.roundToInt

/** Theme, font family, font scale and other UI-only preferences. */
class AppearanceActivity : BaseActivity() {

    private lateinit var rgTheme: RadioGroup
    private lateinit var swFollowFont: Switch
    private lateinit var swFollowScale: Switch
    private lateinit var sbFontScale: SeekBar
    private lateinit var tvScaleValue: TextView
    private lateinit var cbMemIndicator: CheckBox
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

        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }

        when (UiPrefs.themeMode(this)) {
            UiPrefs.THEME_LIGHT -> rgTheme.check(R.id.rbThemeLight)
            UiPrefs.THEME_DARK -> rgTheme.check(R.id.rbThemeDark)
            else -> rgTheme.check(R.id.rbThemeSystem)
        }
        swFollowFont.isChecked = UiPrefs.followSystemFont(this)
        swFollowScale.isChecked = UiPrefs.followSystemFontScale(this)
        cbMemIndicator.isChecked = UiPrefs.showMemoryIndicator(this)
        updateScaleUi()
        binding = false

        rgTheme.setOnCheckedChangeListener { _, checkedId ->
            if (binding) return@setOnCheckedChangeListener
            val mode = when (checkedId) {
                R.id.rbThemeLight -> UiPrefs.THEME_LIGHT
                R.id.rbThemeDark -> UiPrefs.THEME_DARK
                else -> UiPrefs.THEME_SYSTEM
            }
            UiPrefs.setThemeMode(this, mode)
            val target = UiPrefs.nightMode(this)
            if (AppCompatDelegate.getDefaultNightMode() != target) {
                switchNightModeSmoothly(target)
            } else {
                recreateSmoothly(target)
            }
        }

        swFollowFont.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setFollowSystemFont(this, checked)
            recreateSmoothly()
        }

        swFollowScale.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            if (!checked && !UiPrefs.hasCustomFontScale(this)) {
                UiPrefs.setFontScale(this, systemFontScale())
            }
            UiPrefs.setFollowSystemFontScale(this, checked)
            recreateSmoothly()
        }

        sbFontScale.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                tvScaleValue.text = "${progressToPercent(progress)}%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (binding) return
                UiPrefs.setFontScale(this@AppearanceActivity, progressToScale(seekBar?.progress ?: 4))
                recreateSmoothly()
            }
        })

        cbMemIndicator.setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            UiPrefs.setShowMemoryIndicator(this, checked)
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

    private fun progressToPercent(progress: Int): Int =
        (progressToScale(progress) * 100).roundToInt()

    private fun scaleToProgress(scale: Float): Int {
        val step = (UiPrefs.MAX_FONT_SCALE - UiPrefs.MIN_FONT_SCALE) / 12f
        return ((scale - UiPrefs.MIN_FONT_SCALE) / step).roundToInt().coerceIn(0, 12)
    }
}
