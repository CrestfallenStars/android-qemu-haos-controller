package com.haos.ctl

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton

class ServicesFragment : Fragment(), StatusStore.Listener, ThemeAware {

    private lateinit var btnAutoDetect: MaterialButton
    private lateinit var pbDetect: ProgressBar
    private lateinit var tvAutoResult: TextView
    private lateinit var tvServiceCount: TextView
    private lateinit var llServiceCards: LinearLayout
    private lateinit var tvServiceEmpty: TextView
    private lateinit var tvMdnsHealth: TextView

    private var tableLoading = false
    private var pendingTableReload = false
    private var lastTableContent: String? = null
    private var lastTableLoadOk = false
    private var lastSyncedStatusAt = -1L
    private var lastSeenMdnsRunning: Boolean? = null
    private var lastSeenMdnsServices = -1
    private var lastSeenMdnsPid = -1

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_services, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        btnAutoDetect = view.findViewById(R.id.btnAutoDetect)
        pbDetect = view.findViewById(R.id.pbDetect)
        tvAutoResult = view.findViewById(R.id.tvAutoResult)
        tvServiceCount = view.findViewById(R.id.tvServiceCount)
        llServiceCards = view.findViewById(R.id.llServiceCards)
        tvServiceEmpty = view.findViewById(R.id.tvServiceEmpty)
        tvMdnsHealth = view.findViewById(R.id.tvMdnsHealth)

        btnAutoDetect.setOnClickListener { autoDetect() }
        view.findViewById<View>(R.id.btnMdnsHelp).setOnClickListener { showMdnsHelp() }
        loadTable(forceRender = true)
        renderMdnsHealth(StatusStore.latest().status)
    }

    private fun showMdnsHelp() {
        alertDialogBuilder()
            .setTitle(R.string.svc_help_title)
            .setMessage(R.string.svc_help_body)
            .setPositiveButton(R.string.common_got_it, null)
            .show()
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
    }

    override fun onStop() {
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (view != null && !isHidden) {
            renderMdnsHealth(StatusStore.latest().status)
            loadTable()
            StatusStore.refresh()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            renderMdnsHealth(StatusStore.latest().status)
            loadTable()
            StatusStore.refresh()
        }
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        if (!isAdded || view == null) return
        renderMdnsHealth(s.status)
        val st = s.status ?: return
        if (isResumed && !isHidden) {
            val mdnsChanged = lastSeenMdnsRunning != st.mdnsRunning ||
                lastSeenMdnsServices != st.mdnsServices ||
                lastSeenMdnsPid != st.mdnsPid
            val freshTick = s.at > 0L && s.at != lastSyncedStatusAt
            if (!lastTableLoadOk || mdnsChanged || freshTick) {
                lastSyncedStatusAt = s.at
                lastSeenMdnsRunning = st.mdnsRunning
                lastSeenMdnsServices = st.mdnsServices
                lastSeenMdnsPid = st.mdnsPid
                loadTable()
            }
        }
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        if (!isAdded || view == null) return
        renderMdnsHealth(StatusStore.latest().status)
        lastTableContent?.let { renderTable(it) }
    }

    private fun renderMdnsHealth(status: Status?) {
        when {
            status == null -> {
                tvMdnsHealth.text = getString(R.string.common_reading)
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_idle)
                tvMdnsHealth.setTextColor(color(R.color.text_secondary))
            }
            status.mdnsRunning -> {
                tvMdnsHealth.text = getString(R.string.dash_mdns_running_count, status.mdnsServices)
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_ok)
                tvMdnsHealth.setTextColor(color(R.color.ok))
            }
            else -> {
                tvMdnsHealth.text = getString(R.string.common_stopped)
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_bad)
                tvMdnsHealth.setTextColor(color(R.color.warn))
            }
        }
    }

    private fun loadTable(forceRender: Boolean = false) {
        if (tableLoading) {
            pendingTableReload = true
            return
        }
        tableLoading = true
        Actions.read("read-mdns-table", { RootShell.readFile(RootShell.SERVICES_FILE) }) { r ->
            tableLoading = false
            if (!isAdded || view == null) {
                pendingTableReload = false
                return@read
            }
            if (r.ok) {
                lastTableLoadOk = true
                if (forceRender || r.out != lastTableContent) {
                    lastTableContent = r.out
                    renderTable(r.out)
                }
            } else {
                lastTableLoadOk = false
                if (lastTableContent == null || forceRender) {
                    llServiceCards.removeAllViews()
                    tvServiceCount.text = "—"
                    tvServiceEmpty.visibility = View.VISIBLE
                    tvServiceEmpty.text = getString(R.string.common_read_failed, r.code, r.text())
                }
            }
            if (pendingTableReload) {
                pendingTableReload = false
                loadTable(forceRender = false)
            }
        }
    }

    private fun renderTable(content: String) {
        val rows = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        tvServiceCount.text = getString(R.string.svc_count_fmt, rows.size)
        llServiceCards.removeAllViews()

        if (rows.isEmpty()) {
            tvServiceEmpty.visibility = View.VISIBLE
            tvServiceEmpty.text = getString(R.string.svc_empty)
            return
        }
        tvServiceEmpty.visibility = View.GONE

        val ctx = requireContext()
        for (line in rows) {
            val f = line.split("|")
            val type = f.getOrNull(0) ?: ""
            val instanceRaw = f.getOrNull(1) ?: ""
            val port = f.getOrNull(2)?.toIntOrNull() ?: 0

            val typeName = Labels.mdnsTypeOrNull(type) ?: type.ifBlank { Labels.mdnsType(type) }
            val instance = instanceRaw.removeSuffix(type).trimEnd('.').ifBlank { getString(R.string.svc_unnamed) }

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = themeDrawable(R.drawable.bg_metric_tile)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val top = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(ctx).apply {
                text = instance
                setTextColor(color(R.color.text_primary))
                TypographyApplier.styleText(this, weight = 600, baseSp = 14f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(ctx).apply {
                text = getString(R.string.svc_port_pill, port.toString())
                setTextColor(color(R.color.on_primary_container))
                setPadding(dp(9), dp(3), dp(9), dp(3))
                background = themeDrawable(R.drawable.bg_pill_info)
                TypographyApplier.styleText(this, weight = 500, baseSp = 11.5f)
            })
            card.addView(top)

            val meta = StringBuilder(typeName)
            if (f.size == 11) {
                // HomeKit 11-field TSV: 0:type|1:instance|2:port|3:md|4:id|5:c#|6:s#|7:ff|8:ci|9:sf|10:sh
                val cfgNum = f[5]
                val stateNum = f[6]
                if (cfgNum.isNotBlank()) meta.append(getString(R.string.svc_meta_cfg, cfgNum))
                if (stateNum.isNotBlank()) meta.append(getString(R.string.svc_meta_state, stateNum))
            } else if (f.size >= 4 && f[3].isNotBlank()) {
                val txt = runCatching { java.net.URLDecoder.decode(f[3], "UTF-8") }.getOrDefault(f[3])
                val keys = txt.split("&")
                    .filter { it.isNotBlank() }
                    .take(3)
                    .map { Labels.txtKey(it.substringBefore("=")) }
                if (keys.isNotEmpty()) meta.append(" · TXT: ").append(keys.joinToString(", "))
            }
            card.addView(TextView(ctx).apply {
                text = meta.toString()
                setTextColor(color(R.color.text_secondary))
                setPadding(0, dp(4), 0, 0)
                TypographyApplier.styleText(this, weight = 400, baseSp = 12f)
            })

            llServiceCards.addView(card)
        }
    }

    private fun autoDetect() {
        val started = Actions.run("mdns-autodetect", { HaosCtl.mdnsAutodetect() }) { r ->
            if (!isAdded || view == null) return@run
            btnAutoDetect.isEnabled = true
            pbDetect.visibility = View.GONE
            tvAutoResult.visibility = View.VISIBLE
            tvAutoResult.text = Formats.detect(r)
            loadTable(forceRender = true)
            StatusStore.refresh()
        }
        if (!started) {
            tvAutoResult.visibility = View.VISIBLE
            tvAutoResult.text = getString(R.string.common_busy_wait)
            return
        }
        btnAutoDetect.isEnabled = false
        pbDetect.visibility = View.VISIBLE
        tvAutoResult.visibility = View.VISIBLE
        tvAutoResult.text = getString(R.string.svc_autodetect_running)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun color(res: Int): Int = themeColor(res)
}
