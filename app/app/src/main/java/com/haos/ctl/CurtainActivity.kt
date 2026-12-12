package com.haos.ctl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import java.lang.ref.WeakReference

/**
 * 切换深浅色时，AppCompat 会重建任务里的活动；重建的一小段时间内任务没有窗口，
 * 屏幕上会出现一帧纯黑。
 *
 * 这层「幕布」是一个纯色全屏窗口，颜色等于目标主题的背景色：盖住重建过程，
 * 等新界面首帧画好后再淡出，观感就成了一次颜色过渡。
 *
 * 用原生 [Activity]（不是 AppCompat 的），才不会跟着一起被重建。
 */
class CurtainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: View
    private var closing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val color = intent?.getIntExtra(EXTRA_COLOR, Color.TRANSPARENT) ?: Color.TRANSPARENT
        root = View(this).apply { setBackgroundColor(color) }
        setContentView(root)
        instance = WeakReference(this)
        handler.postDelayed({ close() }, SAFETY_MS)
    }

    override fun onDestroy() {
        if (instance?.get() === this) instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun close() {
        if (closing || isFinishing) return
        closing = true
        root.animate()
            .alpha(0f)
            .setDuration(170L)
            .withEndAction { finishQuietly() }
            .start()
    }

    private fun finishQuietly() {
        if (!isFinishing) {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    companion object {
        const val EXTRA_COLOR = "curtain_color"
        private const val SAFETY_MS = 1200L

        private var instance: WeakReference<CurtainActivity>? = null

        /** 打开幕布；颜色应等于目标主题的背景色。 */
        fun show(context: Context, color: Int) {
            dismiss()
            val intent = Intent(context, CurtainActivity::class.java)
                .putExtra(EXTRA_COLOR, color)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            context.startActivity(intent)
        }

        /** 新界面的首帧已画好，幕布可以淡出了。 */
        fun contentReady() {
            val activity = instance?.get() ?: return
            activity.handler.post { activity.close() }
        }

        /** 立刻撤掉（重复切换时避免叠加）。 */
        fun dismiss() {
            val activity = instance?.get() ?: return
            activity.finishQuietly()
            instance = null
        }
    }
}
