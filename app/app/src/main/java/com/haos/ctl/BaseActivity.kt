package com.haos.ctl

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate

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
        fadeContentIn()
        // 首帧画好后撤掉切主题时铺的幕布
        window.decorView.postDelayed({ CurtainActivity.contentReady() }, 40L)
    }

    override fun onResume() {
        super.onResume()
        val generation = UiPrefs.fontGeneration(this)
        if (generation != appliedFontGeneration) {
            appliedFontGeneration = generation
            recreateSmoothly()
        }
    }

    // ---------------- 平滑重建 ----------------
    //
    // 重建界面时窗口会被销毁再创建，中间那一帧什么都没有，看起来就是「闪黑一下」。
    // 做法：先把窗口底色铺成目标主题的底色，再把内容淡出（露出底色），
    // 然后重建；新界面把内容从 0 淡入。整个过程没有空白帧，只有一次颜色过渡。

    /** 切换字号/字体等需要重建的场景。 */
    protected fun recreateSmoothly(targetNightMode: Int? = null) {
        fadeContentOut {
            prepareRecreateBackdrop(targetNightMode)
            recreate()
        }
    }

    /** 切换深浅色：交给 AppCompat 重建全部活动，期间用同色幕布盖住没有窗口的空档。 */
    protected fun switchNightModeSmoothly(targetNightMode: Int) {
        val bg = backgroundFor(targetNightMode)
        fadeContentOut {
            runCatching { window.setBackgroundDrawable(ColorDrawable(bg)) }
            CurtainActivity.show(this, bg)
            // 等幕布真正显示出来再重建，否则重建可能先于幕布首帧
            window.decorView.postDelayed({
                AppCompatDelegate.setDefaultNightMode(targetNightMode)
            }, 90L)
        }
    }

    private fun contentView(): View? = findViewById(android.R.id.content)

    private fun fadeContentOut(onDone: () -> Unit) {
        val content = contentView()
        if (content == null) {
            onDone()
            return
        }
        content.animate().cancel()
        content.animate()
            .alpha(0f)
            .setDuration(110L)
            .withEndAction(onDone)
            .start()
    }

    private fun fadeContentIn() {
        val content = contentView() ?: return
        content.animate().cancel()
        content.alpha = 0f
        content.animate().alpha(1f).setDuration(150L).start()
    }

    /**
     * 把窗口底色换成目标主题的底色，这样重建期间看到的是「目标底色」而不是黑屏。
     */
    private fun prepareRecreateBackdrop(targetNightMode: Int?) {
        runCatching {
            window.setBackgroundDrawable(ColorDrawable(backgroundFor(targetNightMode)))
        }
    }

    private fun backgroundFor(targetNightMode: Int?): Int {
        if (targetNightMode == null) return getColor(R.color.bg)
        val night = when (targetNightMode) {
            AppCompatDelegate.MODE_NIGHT_YES -> Configuration.UI_MODE_NIGHT_YES
            AppCompatDelegate.MODE_NIGHT_NO -> Configuration.UI_MODE_NIGHT_NO
            else -> return getColor(R.color.bg)
        }
        val config = Configuration(resources.configuration)
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
        return createConfigurationContext(config).getColor(R.color.bg)
    }
}
