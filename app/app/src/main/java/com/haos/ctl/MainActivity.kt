package com.haos.ctl

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single-activity shell: one header, four tabs, shared status source.
 */
class MainActivity : BaseActivity(), StatusStore.Listener, FullscreenHost {

    private lateinit var tvHeaderSub: TextView
    private lateinit var tvHeaderBadge: TextView
    private var currentTab = 0
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val tabIds = intArrayOf(
        R.id.navDashboard, R.id.navServices, R.id.navLogs, R.id.navSettings
    )
    private val iconIds = intArrayOf(
        R.id.navIconDashboard, R.id.navIconServices, R.id.navIconLogs, R.id.navIconSettings
    )
    private val textIds = intArrayOf(
        R.id.navTextDashboard, R.id.navTextServices, R.id.navTextLogs, R.id.navTextSettings
    )

    /** 未选中用空心线条，选中用实心图形。 */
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
        tvHeaderSub = findViewById(R.id.tvHeaderSub)
        tvHeaderBadge = findViewById(R.id.tvHeaderBadge)

        tabIds.forEachIndexed { i, id ->
            findViewById<View>(id).setOnClickListener { selectTab(i) }
        }

        val fromIntent = intent?.getIntExtra(EXTRA_TAB, -1) ?: -1
        currentTab = savedInstanceState?.getInt(KEY_TAB, 0)
            ?: if (fromIntent in 0..3) fromIntent else 0
        selectTab(currentTab)

        HaosService.start(this, false)
        StatusStore.start()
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
            val icon = findViewById<ImageView>(iconIds[i])
            icon.setImageResource(if (isSelected) iconFilled[i] else iconOutline[i])
            icon.setColorFilter(color)
            findViewById<TextView>(textIds[i]).setTextColor(color)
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
        when (phase.tone) {
            StatusPhase.Tone.OK -> {
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_ok)
                tvHeaderBadge.setTextColor(ContextCompat.getColor(this, R.color.ok))
            }
            StatusPhase.Tone.INFO -> {
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_info)
                tvHeaderBadge.setTextColor(ContextCompat.getColor(this, R.color.primary))
            }
            StatusPhase.Tone.WARN -> {
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_bad)
                tvHeaderBadge.setTextColor(ContextCompat.getColor(this, R.color.warn))
            }
            StatusPhase.Tone.IDLE -> {
                tvHeaderBadge.setBackgroundResource(R.drawable.bg_pill_idle)
                tvHeaderBadge.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            }
        }
        tvHeaderSub.text = if (st == null) {
            s.error ?: if (s.loading) "正在读取状态…" else "状态不可用"
        } else {
            "更新于 ${timeFmt.format(Date(s.at))}"
        }
    }

    override fun onBackPressed() {
        if (currentTab != 0) {
            selectTab(0)
        } else {
            super.onBackPressed()
        }
    }

    /** 日志页「全屏」：隐藏顶部栏与底栏，把内容区整块让给日志面板。 */
    override fun setChromeVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.headerBar).visibility = v
        findViewById<View>(R.id.headerDivider).visibility = v
        findViewById<View>(R.id.bottomNav).visibility = v
    }

    companion object {
        private const val KEY_TAB = "selected_tab"
        private const val EXTRA_TAB = "tab"
    }
}
