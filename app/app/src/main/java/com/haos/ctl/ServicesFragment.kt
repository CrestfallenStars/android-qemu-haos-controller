package com.haos.ctl

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.Fragment

class ServicesFragment : Fragment(), StatusStore.Listener {

    private lateinit var btnAutoDetect: Button
    private lateinit var pbDetect: ProgressBar
    private lateinit var tvAutoResult: TextView
    private lateinit var tvServiceCount: TextView
    private lateinit var tvServiceList: TextView
    private lateinit var tvMdnsHealth: TextView

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_services, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        btnAutoDetect = view.findViewById(R.id.btnAutoDetect)
        pbDetect = view.findViewById(R.id.pbDetect)
        tvAutoResult = view.findViewById(R.id.tvAutoResult)
        tvServiceCount = view.findViewById(R.id.tvServiceCount)
        tvServiceList = view.findViewById(R.id.tvServiceList)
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
        if (isAdded) renderMdnsHealth(s.status)
    }

    private fun renderMdnsHealth(status: Status?) {
        tvMdnsHealth.text = when {
            status == null -> "当前状态：读取中…"
            status.mdnsRunning -> "当前状态：mDNS 运行中 · ${status.mdnsServices} 条广播"
            else -> "当前状态：mDNS 已停止"
        }
    }

    private fun loadTable() {
        Actions.read("读取服务表", { RootShell.readFile(RootShell.SERVICES_FILE) }) { r ->
            if (!isAdded) return@read
            if (r.ok) {
                renderTable(r.out)
            } else {
                tvServiceCount.text = ""
                tvServiceList.text = "读取失败 rc=${r.code}\n" + r.text()
            }
        }
    }

    private fun renderTable(content: String) {
        val rows = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        tvServiceCount.text = "${rows.size} 条"
        if (rows.isEmpty()) {
            tvServiceList.text = "（空）"
            return
        }

        val sb = StringBuilder()
        for (line in rows) {
            val f = line.split("|")
            val type = f.getOrNull(0) ?: ""
            val instanceRaw = f.getOrNull(1) ?: ""
            val port = f.getOrNull(2)?.toIntOrNull() ?: 0

            var name = Labels.mdnsType(type)
            if (name == "其他 mDNS 服务" && type.isNotBlank()) name += "（$type）"
            val instance = instanceRaw.removeSuffix(type).trimEnd('.').ifBlank { "（未命名）" }

            sb.append("• ").append(name).append(" · ").append(instance).append('\n')
            sb.append("   端口 ").append(port)
            if (f.size == 11) {
                val c = f[6]
                val s = f[7]
                if (c.isNotBlank()) sb.append(" · 配置版本 ").append(c)
                if (s.isNotBlank()) sb.append(" · 状态版本 ").append(s)
            } else if (f.size >= 4) {
                val txt = try {
                    java.net.URLDecoder.decode(f[3], "UTF-8")
                } catch (e: Exception) {
                    f[3]
                }
                val keys = txt.split("&")
                    .filter { it.isNotBlank() }
                    .take(3)
                    .map { Labels.txtKey(it.substringBefore("=")) }
                if (keys.isNotEmpty()) sb.append(" · TXT ").append(keys.joinToString(", "))
            }
            sb.append('\n')
        }
        tvServiceList.text = sb.toString().trimEnd()
    }

    private fun autoDetect() {
        val started = Actions.run("自动探测", { HaosCtl.mdnsAutodetect() }) { r ->
            if (!isAdded) return@run
            btnAutoDetect.isEnabled = true
            pbDetect.visibility = View.GONE
            tvAutoResult.text = Formats.detect(r)
            loadTable()
            StatusStore.refresh()
        }
        if (!started) {
            tvAutoResult.text = "有操作正在执行，请稍候"
            return
        }
        btnAutoDetect.isEnabled = false
        pbDetect.visibility = View.VISIBLE
        tvAutoResult.text = "自动探测中（约 1–2 分钟）…"
    }
}
