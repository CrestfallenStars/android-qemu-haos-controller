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
        loadTable()
        renderMdnsHealth(StatusStore.latest().status)
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
    }

    override fun onStop() {
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        if (isAdded && view != null) renderMdnsHealth(s.status)
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        if (!isAdded || view == null) return
        renderMdnsHealth(StatusStore.latest().status)
    }

    private fun renderMdnsHealth(status: Status?) {
        when {
            status == null -> {
                tvMdnsHealth.text = "读取中"
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_idle)
                tvMdnsHealth.setTextColor(color(R.color.text_secondary))
            }
            status.mdnsRunning -> {
                tvMdnsHealth.text = "运行中 · ${status.mdnsServices} 条"
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_ok)
                tvMdnsHealth.setTextColor(color(R.color.ok))
            }
            else -> {
                tvMdnsHealth.text = "已停止"
                tvMdnsHealth.background = themeDrawable(R.drawable.bg_pill_bad)
                tvMdnsHealth.setTextColor(color(R.color.warn))
            }
        }
    }

    private fun loadTable() {
        Actions.read("读取服务表", { RootShell.readFile(RootShell.SERVICES_FILE) }) { r ->
            if (!isAdded || view == null) return@read
            if (r.ok) {
                renderTable(r.out)
            } else {
                llServiceCards.removeAllViews()
                tvServiceCount.text = "—"
                tvServiceEmpty.visibility = View.VISIBLE
                tvServiceEmpty.text = "读取失败 rc=${r.code}\n" + r.text()
            }
        }
    }

    private fun renderTable(content: String) {
        val rows = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        tvServiceCount.text = "${rows.size} 条"
        llServiceCards.removeAllViews()

        if (rows.isEmpty()) {
            tvServiceEmpty.visibility = View.VISIBLE
            tvServiceEmpty.text = "暂无配置的服务广播"
            return
        }
        tvServiceEmpty.visibility = View.GONE

        val ctx = requireContext()
        for (line in rows) {
            val f = line.split("|")
            val type = f.getOrNull(0) ?: ""
            val instanceRaw = f.getOrNull(1) ?: ""
            val port = f.getOrNull(2)?.toIntOrNull() ?: 0

            var typeName = Labels.mdnsType(type)
            if (typeName == "其他 mDNS 服务" && type.isNotBlank()) typeName = type
            val instance = instanceRaw.removeSuffix(type).trimEnd('.').ifBlank { "（未命名）" }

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
                text = ":$port"
                setTextColor(color(R.color.on_primary_container))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = themeDrawable(R.drawable.bg_pill_info)
                TypographyApplier.styleText(this, weight = 400, baseSp = 12f, monospace = true)
            })
            card.addView(top)

            val meta = StringBuilder(typeName)
            if (f.size == 11) {
                // HomeKit 11-field TSV: 0:type|1:instance|2:port|3:md|4:id|5:c#|6:s#|7:ff|8:ci|9:sf|10:sh
                val cfgNum = f[5]
                val stateNum = f[6]
                if (cfgNum.isNotBlank()) meta.append(" · 配置版本 ").append(cfgNum)
                if (stateNum.isNotBlank()) meta.append(" · 状态版本 ").append(stateNum)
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
        val started = Actions.run("自动探测", { HaosCtl.mdnsAutodetect() }) { r ->
            if (!isAdded || view == null) return@run
            btnAutoDetect.isEnabled = true
            pbDetect.visibility = View.GONE
            tvAutoResult.visibility = View.VISIBLE
            tvAutoResult.text = Formats.detect(r)
            loadTable()
            StatusStore.refresh()
        }
        if (!started) {
            tvAutoResult.visibility = View.VISIBLE
            tvAutoResult.text = "有操作正在执行，请稍候"
            return
        }
        btnAutoDetect.isEnabled = false
        pbDetect.visibility = View.VISIBLE
        tvAutoResult.visibility = View.VISIBLE
        tvAutoResult.text = "自动探测中（约 30–90 秒）…"
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun color(res: Int): Int = themeColor(res)
}
