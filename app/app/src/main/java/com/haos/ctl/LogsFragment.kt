package com.haos.ctl

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.fragment.app.Fragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Logs with incremental tailing: the first load (or "重新加载") pulls a baseline
 * of N lines, then every refresh only fetches bytes appended since the last offset.
 */
class LogsFragment : Fragment() {

    private lateinit var spSource: Spinner
    private lateinit var spLines: Spinner
    private lateinit var spInterval: Spinner
    private lateinit var swAuto: Switch
    private lateinit var tvLog: TextView
    private lateinit var tvLogInfo: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnReload: Button
    private lateinit var btnJumpLatest: Button
    private lateinit var svLog: ScrollView

    private val sources = listOf("串口日志", "mDNS 日志")
    private val sourceKeys = listOf("serial", "mdns")
    private val lineLabels = listOf("最近 100 行", "最近 200 行", "最近 500 行", "最近 1000 行")
    private val lineValues = listOf(100, 200, 500, 1000)
    private val intervalLabels = listOf("3 秒", "5 秒", "10 秒")
    private val intervalValues = listOf(3000L, 5000L, 10000L)

    private val autoHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val buffer = StringBuilder()

    private var offset = -1L
    private var generation = 0
    private var loading = false
    private var trimmed = false
    private var programmaticScroll = false
    private var following = true

    private var lastSourceLabel = ""
    private var lastBaseLines = 200
    private var lastAt = ""
    private var lastDelta = 0
    private var lastMode = "baseline"

    private var lastSourcePos = -1
    private var lastLinesPos = -1
    private var lastIntervalPos = -1

    private val autoTick = object : Runnable {
        override fun run() {
            if (!autoEnabled()) return
            if (!loading) load()
            autoHandler.postDelayed(this, intervalMs())
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_logs, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        spSource = view.findViewById(R.id.spSource)
        spLines = view.findViewById(R.id.spLines)
        spInterval = view.findViewById(R.id.spInterval)
        swAuto = view.findViewById(R.id.swAuto)
        tvLog = view.findViewById(R.id.tvLog)
        tvLogInfo = view.findViewById(R.id.tvLogInfo)
        btnRefresh = view.findViewById(R.id.btnRefresh)
        btnReload = view.findViewById(R.id.btnReload)
        btnJumpLatest = view.findViewById(R.id.btnJumpLatest)
        svLog = view.findViewById(R.id.svLog)

        offset = -1
        buffer.setLength(0)
        trimmed = false
        generation++

        spSource.adapter = simpleAdapter(sources)
        spLines.adapter = simpleAdapter(lineLabels)
        spInterval.adapter = simpleAdapter(intervalLabels)
        spLines.setSelection(1)
        spInterval.setSelection(1)
        spInterval.isEnabled = false
        lastSourcePos = spSource.selectedItemPosition
        lastLinesPos = spLines.selectedItemPosition
        lastIntervalPos = spInterval.selectedItemPosition

        spSource.onItemSelectedListener = selection { pos ->
            if (pos == lastSourcePos) return@selection
            lastSourcePos = pos
            reloadAll()
        }
        spLines.onItemSelectedListener = selection { pos ->
            if (pos == lastLinesPos) return@selection
            lastLinesPos = pos
            reloadAll()
        }
        spInterval.onItemSelectedListener = selection { pos ->
            if (pos == lastIntervalPos) return@selection
            lastIntervalPos = pos
            if (swAuto.isChecked) {
                scheduleAuto(immediate = false)
                renderInfo()
            }
        }

        swAuto.setOnCheckedChangeListener { _, checked ->
            spInterval.isEnabled = checked
            if (checked) startAuto() else stopAuto()
            renderInfo()
        }
        btnJumpLatest.setOnClickListener {
            following = true
            scrollToBottom()
        }
        svLog.setOnScrollChangeListener { _, _, _, _, _ ->
            // 默认逻辑：上滑暂停跟随，滚到底部自动恢复；程序滚动不算用户操作。
            if (!programmaticScroll) {
                following = atBottom()
            }
            updateJumpButton()
        }
        btnRefresh.setOnClickListener { load() }
        btnReload.setOnClickListener { reloadAll() }
        view.findViewById<Button>(R.id.btnShare).setOnClickListener { share() }

        load()
    }

    override fun onStart() {
        super.onStart()
        startAuto()
    }

    override fun onStop() {
        stopAuto()
        super.onStop()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) stopAuto() else startAuto()
    }

    override fun onDestroyView() {
        stopAuto()
        generation++
        super.onDestroyView()
    }

    private fun selection(onChanged: (Int) -> Unit): AdapterView.OnItemSelectedListener {
        return object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                onChanged(position)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun simpleAdapter(items: List<String>): ArrayAdapter<String> {
        val a = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, items)
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        return a
    }

    private fun autoEnabled(): Boolean = swAuto.isChecked && isAdded && !isHidden

    private fun startAuto() = scheduleAuto(immediate = true)

    private fun scheduleAuto(immediate: Boolean) {
        autoHandler.removeCallbacks(autoTick)
        if (!autoEnabled()) return
        autoHandler.postDelayed(autoTick, if (immediate) 0L else intervalMs())
    }

    private fun stopAuto() {
        autoHandler.removeCallbacks(autoTick)
    }

    private fun intervalMs(): Long =
        intervalValues.getOrElse(spInterval.selectedItemPosition) { 5000L }

    private fun lineCount(): Int =
        lineValues.getOrElse(spLines.selectedItemPosition) { 200 }

    /** Reset to a fresh baseline (also invalidates any in-flight read). */
    private fun reloadAll() {
        generation++
        loading = false
        offset = -1
        buffer.setLength(0)
        trimmed = false
        if (swAuto.isChecked) startAuto() else load()
    }

    private fun load() {
        if (loading) return
        val gen = generation
        val which = sourceKeys.getOrElse(spSource.selectedItemPosition) { "serial" }
        val sourceLabel = sources.getOrElse(spSource.selectedItemPosition) { which }
        val baselineLines = lineCount()
        val useOffset = offset
        loading = true
        btnRefresh.isEnabled = false
        btnReload.isEnabled = false
        if (useOffset < 0 && !swAuto.isChecked) tvLogInfo.text = "加载中…"

        val label = if (useOffset < 0) "重载日志" else "增量日志"
        Actions.read(label, { HaosCtl.logTail(which, useOffset, baselineLines) }) { r ->
            if (gen != generation) return@read
            loading = false
            if (!isAdded) return@read
            btnRefresh.isEnabled = true
            btnReload.isEnabled = true

            val d = if (r.ok) LogDelta.parse(r.out) else null
            if (d == null) {
                tvLogInfo.text = "读取失败 rc=${r.code}\n" + r.text().take(500)
                return@read
            }

            offset = d.offset
            lastSourceLabel = sourceLabel
            lastAt = timeFmt.format(Date())
            lastDelta = 0
            if (d.reset || useOffset < 0) {
                lastMode = "baseline"
                lastBaseLines = baselineLines
                buffer.setLength(0)
                buffer.append(d.text)
                trimmed = false
            } else {
                lastMode = "delta"
                lastDelta = d.text.length
                if (d.text.isNotEmpty()) {
                    buffer.append(d.text)
                    if (buffer.length > MAX_CHARS) {
                        buffer.delete(0, buffer.length - MAX_CHARS)
                        trimmed = true
                    }
                }
            }
            renderLog()
            renderInfo()
        }
    }

    private fun renderLog() {
        val oldY = svLog.scrollY
        val follow = following
        val prefix = if (trimmed) "…（较早日志已截断）\n" else ""
        programmaticScroll = true
        tvLog.text = prefix + buffer.toString().ifBlank { "（空）" }
        tvLog.postDelayed(outer@{
            if (!isAdded || view == null) return@outer
            if (follow) {
                svLog.fullScroll(View.FOCUS_DOWN)
            } else {
                svLog.scrollTo(0, oldY.coerceAtMost(maxScroll()))
            }
            tvLog.postDelayed(inner@{
                if (!isAdded || view == null) return@inner
                updateJumpButton()
                programmaticScroll = false
            }, 120)
        }, 80)
    }

    private fun scrollToBottom() {
        if (!isAdded || view == null) return
        programmaticScroll = true
        tvLog.postDelayed(outer@{
            if (!isAdded || view == null) return@outer
            svLog.fullScroll(View.FOCUS_DOWN)
            tvLog.postDelayed(inner@{
                if (!isAdded || view == null) return@inner
                updateJumpButton()
                programmaticScroll = false
            }, 120)
        }, 60)
    }

    private fun atBottom(): Boolean {
        if (!isAdded || view == null) return true
        return svLog.scrollY + svLog.height >= tvLog.height - dp(16)
    }

    private fun maxScroll(): Int = (tvLog.height - svLog.height).coerceAtLeast(0)

    private fun updateJumpButton() {
        if (!isAdded || view == null) return
        val canScroll = tvLog.height > svLog.height
        btnJumpLatest.visibility = if (canScroll && !following) View.VISIBLE else View.GONE
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun renderInfo() {
        if (lastAt.isEmpty()) return
        val sb = StringBuilder(lastSourceLabel)
        sb.append(" · ")
        if (lastMode == "baseline") {
            sb.append("初始 ").append(lastBaseLines).append(" 行")
        } else if (lastDelta > 0) {
            sb.append("+").append(lastDelta).append(" 字符")
        } else {
            sb.append("无新增")
        }
        if (trimmed) sb.append(" · 已截断")
        sb.append(" · 共 ").append(buffer.length).append(" 字符 · ").append(lastAt)
        if (swAuto.isChecked) {
            sb.append(" · 自动 ").append(intervalLabels.getOrElse(spInterval.selectedItemPosition) { "5 秒" })
        }
        tvLogInfo.text = sb.toString()
    }

    private fun share() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "HAOS 日志")
            putExtra(Intent.EXTRA_TEXT, tvLog.text.toString())
        }
        try {
            startActivity(Intent.createChooser(intent, "分享日志"))
        } catch (e: Exception) {
            tvLogInfo.text = "无法分享：${e.message}"
        }
    }

    companion object {
        private const val MAX_CHARS = 120_000
    }
}
