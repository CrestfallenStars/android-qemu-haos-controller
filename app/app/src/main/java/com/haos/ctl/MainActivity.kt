package com.haos.ctl

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single-activity shell: compact status header, four tabs with Material 3 pill
 * navigation indicator, and shared live status store.
 */
class MainActivity : BaseActivity(), StatusStore.Listener, FullscreenHost {

    private lateinit var vHeaderDot: View
    private lateinit var tvHeaderSub: TextView
    private lateinit var tvHeaderBadge: TextView
    private lateinit var headerBar: View
    private lateinit var headerDivider: View
    private lateinit var bottomNav: View
    private var currentTab = 0
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val tabIds = intArrayOf(
        R.id.navDashboard, R.id.navServices, R.id.navLogs, R.id.navSettings
    )
    private val pillIds = intArrayOf(
        R.id.navPillDashboard, R.id.navPillServices, R.id.navPillLogs, R.id.navPillSettings
    )
    private val iconIds = intArrayOf(
        R.id.navIconDashboard, R.id.navIconServices, R.id.navIconLogs, R.id.navIconSettings
    )
    private val textIds = intArrayOf(
        R.id.navTextDashboard, R.id.navTextServices, R.id.navTextLogs, R.id.navTextSettings
    )

    private val iconOutline = intArrayOf(
        R.drawable.ic_nav_overview, R.drawable.ic_nav_services,
        R.drawable.ic_nav_logs, R.drawable.ic_nav_settings
    )
    private val iconFilled = intArrayOf(
        R.drawable.ic_nav_overview_filled, R.drawable.ic_nav_services_filled,
        R.drawable.ic_nav_logs_filled, R.drawable.ic_nav_settings_filled
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        vHeaderDot = findViewById(R.id.vHeaderDot)
        tvHeaderSub = findViewById(R.id.tvHeaderSub)
        tvHeaderBadge = findViewById(R.id.tvHeaderBadge)
        headerBar = findViewById(R.id.headerBar)
        headerDivider = findViewById(R.id.headerDivider)
        bottomNav = findViewById(R.id.bottomNav)

        tabIds.forEachIndexed { i, id ->
            findViewById<View>(id).setOnClickListener { selectTab(i) }
        }

        val fromIntent = intent?.getIntExtra(EXTRA_TAB, -1) ?: -1
        currentTab = savedInstanceState?.getInt(KEY_TAB, 0)
            ?: if (fromIntent in 0..3) fromIntent else 0
        selectTab(currentTab)

        requestNotificationPermissionIfNeeded()
        HaosService.start(this, false)
        StatusStore.start()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIF
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val tab = intent.getIntExtra(EXTRA_TAB, -1)
        if (tab in 0..3) selectTab(tab)
    }

    private fun selectTab(index: Int) {
        setChromeVisible(true)
        Log.d("haos-ui", "select tab $index")
        currentTab = index
        val fm = supportFragmentManager
        val ft = fm.beginTransaction()
        for (f in fm.fragments) ft.hide(f)

        val tag = "tab$index"
        val existing = fm.findFragmentByTag(tag)
        if (existing == null) {
            ft.add(R.id.content, createFragment(index), tag)
        } else {
            ft.show(existing)
        }
        ft.commitAllowingStateLoss()
        updateNav(index)
    }

    private fun createFragment(index: Int): Fragment = when (index) {
        0 -> DashboardFragment()
        1 -> ServicesFragment()
        2 -> LogsFragment()
        else -> SettingsFragment()
    }

    private fun updateNav(selected: Int) {
        val active = ContextCompat.getColor(this, R.color.nav_selected)
        val normal = ContextCompat.getColor(this, R.color.nav_normal)
        for (i in 0..3) {
            val isSelected = i == selected
            val color = if (isSelected) active else normal
            val pill = findViewById<View>(pillIds[i])
            val icon = findViewById<ImageView>(iconIds[i])
            val label = findViewById<TextView>(textIds[i])

            pill.setBackgroundResource(if (isSelected) R.drawable.bg_nav_indicator else 0)
            icon.setImageResource(if (isSelected) iconFilled[i] else iconOutline[i])
            icon.setColorFilter(color)
            label.setTextColor(color)
            if (isSelected) {
                pill.scaleX = 0.85f
                pill.animate().scaleX(1f).setDuration(160L).setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_TAB, currentTab)
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
        StatusStore.refresh()
    }

    override fun onStop() {
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        val st = s.status
        val phase = StatusPhase.of(st, s.error, s.uiFailStreak)
        tvHeaderBadge.text = phase.label

        val dotColor: Int
        when (phase.tone) {
            StatusPhase.Tone.OK -> {
                dotColor = ContextCompat.getColor(this, R.color.ok)
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_ok)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.INFO -> {
                dotColor = ContextCompat.getColor(this, R.color.primary)
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_info)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.WARN -> {
                dotColor = ContextCompat.getColor(this, R.color.warn)
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_bad)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.IDLE -> {
                dotColor = ContextCompat.getColor(this, R.color.muted)
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_idle)
                tvHeaderBadge.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            }
        }
        vHeaderDot.backgroundTintList = ColorStateList.valueOf(dotColor)

        // Never conceal polling errors behind a fresh timestamp
        tvHeaderSub.text = when {
            s.error != null && s.at > 0L ->
                "${s.error} · 上次成功 ${timeFmt.format(Date(s.at))}"
            s.error != null ->
                s.error
            st == null ->
                if (s.loading) "正在读取状态…" else "状态不可用"
            else ->
                "更新于 ${timeFmt.format(Date(s.at))}"
        }
        tvHeaderSub.setTextColor(
            ContextCompat.getColor(
                this,
                if (s.error != null) R.color.warn else R.color.text_secondary
            )
        )
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (currentTab != 0) {
            selectTab(0)
        } else {
            super.onBackPressed()
        }
    }

    override fun setChromeVisible(visible: Boolean) {
        val targetVis = if (visible) View.VISIBLE else View.GONE
        val views = listOf(headerBar, headerDivider, bottomNav)
        for (v in views) {
            v.animate().cancel()
            if (visible) {
                if (v.visibility != View.VISIBLE) {
                    v.alpha = 0f
                    v.visibility = View.VISIBLE
                    v.animate().alpha(1f).setDuration(200L).start()
                }
            } else {
                if (v.visibility == View.VISIBLE) {
                    v.animate().alpha(0f).setDuration(180L).withEndAction {
                        v.visibility = targetVis
                        v.alpha = 1f
                    }.start()
                }
            }
        }
    }

    companion object {
        private const val KEY_TAB = "selected_tab"
        private const val EXTRA_TAB = "tab"
        private const val REQ_NOTIF = 1001
    }
}
