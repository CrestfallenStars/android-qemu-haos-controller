package com.haos.ctl

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

/**
 * Base activity applying custom font scale and providing continuous crossfade
 * transitions (via live window snapshot overlay) on theme or scale changes.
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
        super.onCreate(savedInstanceState)
        // Once the newly recreated window draws its first frame, fade out the previous-screen overlay
        window.decorView.post {
            window.decorView.postDelayed({ CurtainActivity.contentReady() }, 32L)
        }
    }

    override fun onResume() {
        super.onResume()
        val generation = UiPrefs.fontGeneration(this)
        if (generation != appliedFontGeneration) {
            appliedFontGeneration = generation
            recreateSmoothly()
        }
    }

    protected fun recreateSmoothly() {
        val snap = captureWindowSnapshot()
        CurtainActivity.show(this, getColor(R.color.bg), snap)
        window.decorView.postDelayed({
            if (!isFinishing && !isDestroyed) {
                recreate()
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }, 48L)
    }

    protected fun switchNightModeSmoothly(targetNightMode: Int) {
        val snap = captureWindowSnapshot()
        CurtainActivity.show(this, getColor(R.color.bg), snap)
        window.decorView.postDelayed({
            AppCompatDelegate.setDefaultNightMode(targetNightMode)
        }, 48L)
    }

    private fun captureWindowSnapshot(): Bitmap? {
        val v = window?.decorView ?: return null
        if (v.width <= 0 || v.height <= 0) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            v.draw(canvas)
            bmp
        }.getOrNull()
    }
}
