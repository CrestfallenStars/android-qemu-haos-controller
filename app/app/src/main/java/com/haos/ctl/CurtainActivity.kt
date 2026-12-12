package com.haos.ctl

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import java.lang.ref.WeakReference

/**
 * Seamless crossfade overlay for theme and font-scale recreation.
 *
 * Holds a live bitmap snapshot of the previous screen across AppCompat Activity
 * recreation so old content remains visible and crossfades smoothly into the
 * newly rendered Activity with zero blank/black frames.
 */
class CurtainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: View
    private var closing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val snap = pendingSnapshot
        pendingSnapshot = null
        val fallbackColor = intent?.getIntExtra(EXTRA_COLOR, Color.TRANSPARENT) ?: Color.TRANSPARENT

        root = if (snap != null && !snap.isRecycled) {
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                setImageBitmap(snap)
            }
        } else {
            View(this).apply { setBackgroundColor(fallbackColor) }
        }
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
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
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
        private const val SAFETY_MS = 900L

        private var instance: WeakReference<CurtainActivity>? = null
        private var pendingSnapshot: Bitmap? = null

        fun show(context: Context, fallbackColor: Int, snapshot: Bitmap? = null) {
            dismiss()
            pendingSnapshot = snapshot
            val intent = Intent(context, CurtainActivity::class.java)
                .putExtra(EXTRA_COLOR, fallbackColor)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            context.startActivity(intent)
        }

        fun contentReady() {
            val activity = instance?.get() ?: return
            activity.handler.post { activity.close() }
        }

        fun dismiss() {
            pendingSnapshot = null
            val activity = instance?.get() ?: return
            activity.finishQuietly()
            instance = null
        }
    }
}
