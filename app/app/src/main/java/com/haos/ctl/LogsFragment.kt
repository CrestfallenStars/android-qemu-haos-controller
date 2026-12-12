package com.haos.ctl

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Logs with incremental tailing: the first load (or "重新加载") pulls a baseline
 * of N lines, then every refresh only fetches bytes appended since the last offset.
 *
 * 控制区改成三行单列设置行（点行弹选择框），把高度让给日志面板；面板还能「全屏」。
 */
class LogsFragment : Fragment() {

    private data class Choice(val label: String, val value: Int)

    private lateinit var tvSourceValue: TextView
    private lateinit var tvLinesValue: TextView
    private lateinit var tvAutoValue: TextView
    private lateinit var tvConfigSummary: TextView
    private lateinit var ivSettingsChevron: android.widget.ImageView
    private lateinit var llSettingRows: View
    private lateinit var llLogControls: View
    private lateinit var tvLog: TextView
    private lateinit var tvLogInfo: TextView
    private lateinit var btnRefresh: Button
    private lateinit var btnReload: Button
    private lateinit var btnFullscreen: Button
    private lateinit var btnJumpLatest: Button
    private lateinit var svLog: ScrollView

    private val sources = listOf("串口日志", "mDNS 日志")
    private val sourceKeys = listOf("serial", "mdns")

    private val lineLabels = listOf("最近 100 行", "最近 200 行", "最近 500 行", "最近 1000 行")
    private val lineValues = listOf(100, 200, 500, 1000)

    private val autoChoices = listOf(
        Choice("关闭", 0),
        Choice("3 秒", 3000),
        Choice("5 秒", 5000),
        Choice("10 秒", 10000)
    )

    private var sourceIndex = 0
    private var linesIndex = 1
    private var autoIndex = 0

    private val autoHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val buffer = StringBuilder()

    private lateinit var palette: LogHighlight.Palette

    private var offset = -1L
    private var generation = 0
    private var loading = false
    private var trimmed = false
    private var programmaticScroll = false
    private var following = true
    private var fullscreen = false
    private var settingsExpanded = false

    private var lastDelta = 0
    private var lastAt = ""

    private val autoTick = object : Runnable {
        override fun run() {
            if (!autoEnabled()) return
            if (!loading) load()
            autoHandler.postDelayed(this, autoMs().toLong())
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_logs, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        tvSourceValue = view.findViewById(R.id.tvSourceValue)
        tvLinesValue = view.findViewById(R.id.tvLinesValue)
        tvAutoValue = view.findViewById(R.id.tvAutoValue)
        tvConfigSummary = view.findViewById(R.id.tvConfigSummary)
        ivSettingsChevron = view.findViewById(R.id.ivSettingsChevron)
        llSettingRows = view.findViewById(R.id.llSettingRows)
        llLogControls = view.findViewById(R.id.llLogControls)
        tvLog = view.findViewById(R.id.tvLog)
        tvLogInfo = view.findViewById(R.id.tvLogInfo)
        btnRefresh = view.findViewById(R.id.btnRefresh)
        btnReload = view.findViewById(R.id.btnReload)
        btnFullscreen = view.findViewById(R.id.btnFullscreen)
        btnJumpLatest = view.findViewById(R.id.btnJumpLatest)
        svLog = view.findViewById(R.id.svLog)

        palette = LogHighlight.Palette(
            timestamp = ContextCompat.getColor(requireContext(), R.color.log_ts),
            info = ContextCompat.getColor(requireContext(), R.color.log_info),
            warn = ContextCompat.getColor(requireContext(), R.color.log_warn),
            error = ContextCompat.getColor(requireContext(), R.color.log_error),
            process = ContextCompat.getColor(requireContext(), R.color.log_proc),
            http = ContextCompat.getColor(requireContext(), R.color.log_http)
        )

        offset = -1
        buffer.setLength(0)
        trimmed = false
        generation++

        bindRows(view)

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
        view.findViewById<Button>(R.id.btnHelp).setOnClickListener { showHelp() }
        btnFullscreen.setOnClickListener { toggleFullscreen() }
        btnFullscreen.text = "全屏"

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
        if (hidden) {
            stopAuto()
            if (fullscreen) toggleFullscreen()
        } else {
            startAuto()
        }
    }

    override fun onDestroyView() {
        stopAuto()
        generation++
        if (fullscreen) {
            fullscreen = false
            (activity as? FullscreenHost)?.setChromeVisible(true)
        }
        super.onDestroyView()
    }

    // ---------------- 设置行 ----------------

    private fun bindRows(view: View) {
        view.findViewById<View>(R.id.rowSource).setOnClickListener {
            pick("日志类型", sources.mapIndexed { i, s -> Choice(s, i) }, sourceIndex) { idx ->
                if (idx != sourceIndex) {
                    sourceIndex = idx
                    tvSourceValue.text = sources[idx]
                    updateConfigSummary()
                    reloadAll()
                }
            }
        }
        view.findViewById<View>(R.id.rowLines).setOnClickListener {
            pick(
                "初始行数",
                lineLabels.mapIndexed { i, l -> Choice(l, i) },
                linesIndex
            ) { idx ->
                if (idx != linesIndex) {
                    linesIndex = idx
                    tvLinesValue.text = lineLabels[idx]
                    updateConfigSummary()
                    reloadAll()
                }
            }
        }
        view.findViewById<View>(R.id.rowAuto).setOnClickListener {
            pick("自动刷新", autoChoices, autoIndex) { idx ->
                autoIndex = idx
                tvAutoValue.text = autoChoices[idx].label
                if (autoMs() > 0) startAuto() else stopAuto()
                updateConfigSummary()
                renderInfo()
            }
        }
        tvSourceValue.text = sources[sourceIndex]
        tvLinesValue.text = lineLabels[linesIndex]
        tvAutoValue.text = autoChoices[autoIndex].label
        view.findViewById<View>(R.id.rowSettingsHeader).setOnClickListener { toggleSettings() }
        applySettingsExpanded()
    }

    /** 设置行默认收起：一行摘要 + 三个动作按钮，把高度让给日志。 */
    private fun toggleSettings() {
        settingsExpanded = !settingsExpanded
        applySettingsExpanded()
    }

    private fun applySettingsExpanded() {
        llSettingRows.visibility = if (settingsExpanded) View.VISIBLE else View.GONE
        ivSettingsChevron.rotation = if (settingsExpanded) 90f else 0f
        updateConfigSummary()
    }

    private fun updateConfigSummary() {
        val auto = if (autoMs() > 0) "自动 ${autoChoices[autoIndex].label}" else "手动"
        tvConfigSummary.text = "${sources[sourceIndex]} · ${lineValues[linesIndex]} 行 · $auto"
    }

    private fun pick(title: String, choices: List<Choice>, checkedIndex: Int, onPick: (Int) -> Unit) {
        val labels = choices.map { it.label }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun autoMs(): Int = autoChoices.getOrElse(autoIndex) { autoChoices[0] }.value

    private fun autoEnabled(): Boolean = autoMs() > 0 && isAdded && !isHidden

    private fun startAuto() {
        autoHandler.removeCallbacks(autoTick)
        if (!autoEnabled()) return
        autoHandler.postDelayed(autoTick, autoMs().toLong())
    }

    private fun stopAuto() = autoHandler.removeCallbacks(autoTick)

    private fun lineCount(): Int = lineValues.getOrElse(linesIndex) { 200 }

    // ---------------- 全屏 ----------------

    private fun toggleFullscreen() {
        fullscreen = !fullscreen
        llLogControls.visibility = if (fullscreen) View.GONE else View.VISIBLE
        btnFullscreen.text = if (fullscreen) "退出全屏" else "全屏"
        (activity as? FullscreenHost)?.setChromeVisible(!fullscreen)
        // 面板保持圆角卡片形状，只是拿到更多高度
        tvLog.postDelayed({ if (isAdded) updateJumpButton() }, 60)
    }

    // ---------------- 读取 ----------------

    /** Reset to a fresh baseline (also invalidates any in-flight read). */
    private fun reloadAll() {
        generation++
        loading = false
        offset = -1
        buffer.setLength(0)
        trimmed = false
        if (autoMs() > 0) startAuto() else load()
    }

    private fun load() {
        if (loading) return
        val gen = generation
        val which = sourceKeys.getOrElse(sourceIndex) { "serial" }
        val sourceLabel = sources.getOrElse(sourceIndex) { which }
        val baselineLines = lineCount()
        val useOffset = offset
        loading = true
        btnRefresh.isEnabled = false
        btnReload.isEnabled = false
        if (useOffset < 0 && autoMs() == 0) tvLogInfo.text = "加载中…"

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
            lastAt = timeFmt.format(Date())
            lastDelta = 0
            if (d.reset || useOffset < 0) {
                buffer.setLength(0)
                buffer.append(d.text)
                trimmed = false
            } else {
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
            renderInfo(sourceLabel, baselineLines)
        }
    }

    private fun renderLog() {
        val oldY = svLog.scrollY
        val follow = following
        val prefix = if (trimmed) "…（较早日志已截断）\n" else ""
        programmaticScroll = true
        tvLog.text = LogHighlight.build(prefix + buffer.toString().ifBlank { "（空）" }, palette)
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

    private fun renderInfo(sourceLabel: String = sources.getOrElse(sourceIndex) { "串口日志" },
                           baselineLines: Int = lineCount()) {
        if (lastAt.isEmpty()) return
        val sb = StringBuilder(sourceLabel)
        sb.append(" · ")
        sb.append("最近 ").append(baselineLines).append(" 行")
        if (lastDelta > 0) sb.append(" · +").append(lastDelta).append(" 字符")
        if (trimmed) sb.append(" · 已截断")
        sb.append(" · 共 ").append(buffer.length).append(" 字符 · ").append(lastAt)
        val auto = autoChoices.getOrElse(autoIndex) { autoChoices[0] }
        if (auto.value > 0) sb.append(" · 自动 ").append(auto.label)
        tvLogInfo.text = sb.toString()
    }

    private fun showHelp() {
        AlertDialog.Builder(requireContext())
            .setTitle("日志说明")
            .setMessage(
                "日志按增量读取：初始行数只影响首次/重新加载基线，之后每次只读取新增的字节。\n\n" +
                    "• 点「日志类型 / 初始行数 / 自动刷新」三行可修改设置；\n" +
                    "• 上滑会暂停跟随，滚到底部自动恢复；\n" +
                    "• 「全屏」会把顶部栏和底栏一起收起，只留日志面板（面板仍是圆角卡片）；\n" +
                    "• 正文按终端习惯着色：时间戳、级别（INFO/WARN/ERROR）、进程名、HTTP 状态码；\n" +
                    "• 只给最近约 8 万字符上色，更早的历史仍可查看，只是不带颜色。"
            )
            .setPositiveButton("知道了", null)
            .show()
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
