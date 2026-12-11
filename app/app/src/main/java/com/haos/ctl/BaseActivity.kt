package com.haos.ctl

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * Applies the selected theme overlay (bundled font) and font scale, and reloads
 * activities when a typography preference changes elsewhere in the app.
 */
open class BaseActivity : AppCompatActivity() {

    private var appliedFontGeneration = -1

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
    }

    override fun onResume() {
        super.onResume()
        val generation = UiPrefs.fontGeneration(this)
        if (generation != appliedFontGeneration) {
            appliedFontGeneration = generation
            recreate()
        }
    }
}
