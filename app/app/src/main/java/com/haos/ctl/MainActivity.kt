package com.haos.ctl

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Single-activity shell: compact status header, four tabs with Material 3 pill
 * navigation indicator, synchronized fullscreen chrome animations, cold-start
 * preflight routing, and shared live status store.
 */
class MainActivity : BaseActivity(), StatusStore.Listener, FullscreenHost {

    private lateinit var vHeaderDot: View
    private lateinit var tvHeaderSub: TextView
    private lateinit var tvHeaderBadge: TextView
    private lateinit var headerBar: View
    private lateinit var headerDivider: View
    private lateinit var bottomNav: View
    private var currentTab = 0
    private var chromeVisible = true
    private var chromeAnimator: ValueAnimator? = null
    private var headerMeasuredH = 0
    private var bottomNavMeasuredH = 0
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
        requestTermuxPermissionIfNeeded()
        HaosService.start(this, false)
        StatusStore.start()
        CapabilityStore.refresh()
        checkStartupSetupIfNeeded(savedInstanceState)
    }

    private fun checkStartupSetupIfNeeded(savedInstanceState: Bundle?) {
        if (savedInstanceState != null || startupChecked) return
        if (intent?.getBooleanExtra(EXTRA_SKIP_PREFLIGHT, false) == true) {
            startupChecked = true
            return
        }
        startupChecked = true
        val skipped = UiPrefs.setupWizardSkipped(this)
        Actions.compute({
            val mode = RootShell.activeMode()
            val installStatus = if (mode != TransportMode.UNAVAILABLE) {
                runCatching { HaosCtl.installStatus() }.getOrNull()
            } else {
                null
            }
            if (installStatus?.state == "running") {
                return@compute SetupWizardLogic.StartupAction.RESUME_RUNNING
            }
            if (skipped) {
                return@compute SetupWizardLogic.StartupAction.NONE
            }
            val preflight = if (mode != TransportMode.UNAVAILABLE) {
                runCatching { HaosCtl.installPreflight() }.getOrNull()
            } else {
                null
            }
            SetupWizardLogic.decideStartupAction(mode, installStatus, preflight, skipped = false)
        }) { action ->
            if (isFinishing || isDestroyed) return@compute
            when (action) {
                SetupWizardLogic.StartupAction.RESUME_RUNNING -> {
                    startActivity(
                        Intent(this, SetupWizardActivity::class.java)
                            .putExtra(SetupWizardActivity.EXTRA_RESUME_RUNNING, true)
                    )
                }
                SetupWizardLogic.StartupAction.LAUNCH_WIZARD -> {
                    startActivity(
                        Intent(this, SetupWizardActivity::class.java)
                            .putExtra(SetupWizardActivity.EXTRA_FROM_SETTINGS, false)
                    )
                }
                SetupWizardLogic.StartupAction.NONE -> Unit
            }
        }
    }

    private fun requestTermuxPermissionIfNeeded() {
        val nr = RootShell.nonRoot() ?: return
        if (nr.isTermuxInstalled() && !nr.hasRunCommandPermission()) {
            Actions.compute({ RootShell.hasRoot() }) { rooted ->
                if (!rooted && !isFinishing && !isDestroyed && !nr.hasRunCommandPermission()) {
                    ActivityCompat.requestPermissions(
                        this,
                        arrayOf(TermuxNonRootTransport.PERM_RUN_COMMAND),
                        REQ_TERMUX
                    )
                }
            }
        }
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

    override fun onDestroy() {
        chromeAnimator?.cancel()
        chromeAnimator = null
        super.onDestroy()
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        updateNav(currentTab, animatePill = false)
        onStatus(StatusStore.latest())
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
        updateNav(index, animatePill = true)
    }

    private fun createFragment(index: Int): Fragment = when (index) {
        0 -> DashboardFragment()
        1 -> ServicesFragment()
        2 -> LogsFragment()
        else -> SettingsFragment()
    }

    private fun updateNav(selected: Int, animatePill: Boolean = true) {
        val active = themeColor(R.color.nav_selected)
        val normal = themeColor(R.color.nav_normal)
        for (i in 0..3) {
            val isSelected = i == selected
            val color = if (isSelected) active else normal
            val pill = findViewById<View>(pillIds[i])
            val icon = findViewById<ImageView>(iconIds[i])
            val label = findViewById<TextView>(textIds[i])

            pill.background = if (isSelected) themeDrawable(R.drawable.bg_nav_indicator) else null
            icon.setImageResource(if (isSelected) iconFilled[i] else iconOutline[i])
            icon.setColorFilter(color)
            label.setTextColor(color)
            // PRD §2.2: bottom nav selected = 500, unselected = 400
            TypographyApplier.setWeight(label, if (isSelected) 500 else 400)
            if (isSelected && animatePill) {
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
                dotColor = themeColor(R.color.ok)
                tvHeaderBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.INFO -> {
                dotColor = themeColor(R.color.primary)
                tvHeaderBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.WARN -> {
                dotColor = themeColor(R.color.warn)
                tvHeaderBadge.background = themeDrawable(R.drawable.bg_pill_bad)
                tvHeaderBadge.setTextColor(dotColor)
            }
            StatusPhase.Tone.IDLE -> {
                dotColor = themeColor(R.color.muted)
                tvHeaderBadge.background = themeDrawable(R.drawable.bg_pill_idle)
                tvHeaderBadge.setTextColor(themeColor(R.color.text_secondary))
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
            themeColor(if (s.error != null) R.color.warn else R.color.text_secondary)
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

    /**
     * Smoothly animates top bar + bottom navigation height and alpha in lockstep
     * with LogsFragment fullscreen transition (zero secondary layout jump).
     */
    override fun setChromeVisible(visible: Boolean) {
        if (visible == chromeVisible && chromeAnimator == null) return
        chromeVisible = visible
        chromeAnimator?.cancel()
        chromeAnimator = null

        val d = resources.displayMetrics.density
        if (headerBar.height > 0) headerMeasuredH = headerBar.height
        if (bottomNav.height > 0) bottomNavMeasuredH = bottomNav.height
        val fullHeaderH = headerMeasuredH.takeIf { it > 0 } ?: (60 * d).toInt()
        val fullNavH = bottomNavMeasuredH.takeIf { it > 0 } ?: (64 * d).toInt()

        val curHeaderH = if (headerBar.visibility == View.VISIBLE) headerBar.height else 0
        val curNavH = if (bottomNav.visibility == View.VISIBLE) bottomNav.height else 0

        val startFrac = ((curHeaderH.toFloat() / fullHeaderH.coerceAtLeast(1))
            .coerceIn(0f, 1f))
        val endFrac = if (visible) 1f else 0f

        if (visible) {
            if (headerBar.visibility != View.VISIBLE) {
                headerBar.layoutParams = headerBar.layoutParams.apply { height = curHeaderH }
                headerBar.alpha = startFrac
                headerBar.visibility = View.VISIBLE
            }
            if (headerDivider.visibility != View.VISIBLE) {
                headerDivider.alpha = startFrac
                headerDivider.visibility = View.VISIBLE
            }
            if (bottomNav.visibility != View.VISIBLE) {
                bottomNav.layoutParams = bottomNav.layoutParams.apply { height = curNavH }
                bottomNav.alpha = startFrac
                bottomNav.visibility = View.VISIBLE
            }
        }

        if (startFrac == endFrac) {
            finishChromeState(visible, fullNavH)
            return
        }

        chromeAnimator = ValueAnimator.ofFloat(startFrac, endFrac).apply {
            duration = CHROME_ANIM_MS
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                headerBar.layoutParams = headerBar.layoutParams.apply {
                    height = (fullHeaderH * f).toInt()
                }
                headerBar.alpha = f
                headerDivider.alpha = f
                bottomNav.layoutParams = bottomNav.layoutParams.apply {
                    height = (fullNavH * f).toInt()
                }
                bottomNav.alpha = f
                headerBar.requestLayout()
                bottomNav.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    chromeAnimator = null
                    if (!cancelled) finishChromeState(visible, fullNavH)
                }
            })
            start()
        }
    }

    private fun finishChromeState(visible: Boolean, fullNavH: Int) {
        if (visible) {
            headerBar.visibility = View.VISIBLE
            headerBar.alpha = 1f
            headerBar.layoutParams = headerBar.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            headerDivider.visibility = View.VISIBLE
            headerDivider.alpha = 1f
            bottomNav.visibility = View.VISIBLE
            bottomNav.alpha = 1f
            bottomNav.layoutParams = bottomNav.layoutParams.apply {
                height = fullNavH
            }
        } else {
            headerBar.visibility = View.GONE
            headerBar.alpha = 1f
            headerBar.layoutParams = headerBar.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            headerDivider.visibility = View.GONE
            headerDivider.alpha = 1f
            bottomNav.visibility = View.GONE
            bottomNav.alpha = 1f
            bottomNav.layoutParams = bottomNav.layoutParams.apply {
                height = fullNavH
            }
        }
        headerBar.requestLayout()
        bottomNav.requestLayout()
    }

    companion object {
        private const val KEY_TAB = "selected_tab"
        const val EXTRA_TAB = "tab"
        const val EXTRA_SKIP_PREFLIGHT = "skip_preflight"
        private const val REQ_NOTIF = 1001
        private const val REQ_TERMUX = 1002
        private const val CHROME_ANIM_MS = 220L

        @Volatile
        private var startupChecked = false
    }
}
