package com.haos.ctl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Incremental log viewer with:
 * - Off-main-thread syntax highlighting via [Actions.compute]
 * - Smooth height+alpha fullscreen transition animation
 * - Minimalist corner-bracket icon fullscreen toggle
 * - Hierarchical indented settings accordion
 * - Safe FileProvider sharing (avoids Binder TransactionTooLargeException)
 */
class LogsFragment : Fragment() {

    private data class Choice(val label: String, val value: Int)

    private lateinit var tvSourceValue: TextView
    private lateinit var tvLinesValue: TextView
    private lateinit var tvAutoValue: TextView
    private lateinit var tvConfigSummary: TextView
    private lateinit var ivSettingsChevron: ImageView
    private lateinit var llSettingRows: View
    private lateinit var llLogControls: ViewGroup
    private lateinit var tvLog: TextView
    private lateinit var tvLogInfo: TextView
    private lateinit var btnRefresh: MaterialButton
    private lateinit var btnReload: MaterialButton
    private lateinit var btnFullscreen: ImageButton
    private lateinit var btnJumpLatest: MaterialButton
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
    private var highlightGen = 0
    private var loading = false
    private var trimmed = false
    private var programmaticScroll = false
    private var following = true
    private var fullscreen = false
    private var fullscreenAnimating = false
    private var controlsExpandedHeight = 0
    private var controlsAnimator: ValueAnimator? = null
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
            if (!programmaticScroll && !fullscreenAnimating) {
                following = atBottom()
            }
            if (!fullscreenAnimating) updateJumpButton()
        }
        btnRefresh.setOnClickListener { load() }
        btnReload.setOnClickListener { reloadAll() }
        view.findViewById<View>(R.id.btnShare).setOnClickListener { share() }
        view.findViewById<View>(R.id.btnHelp).setOnClickListener { showHelp() }
        btnFullscreen.setOnClickListener { toggleFullscreen() }
        updateFullscreenIcon()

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
            if (fullscreen) exitFullscreenImmediately()
        } else {
            startAuto()
        }
    }

    override fun onDestroyView() {
        stopAuto()
        autoHandler.removeCallbacksAndMessages(null)
        controlsAnimator?.cancel()
        controlsAnimator = null
        generation++
        highlightGen++
        if (fullscreen) {
            fullscreen = false
            (activity as? FullscreenHost)?.setChromeVisible(true)
        }
        super.onDestroyView()
    }

    // ---------------- Settings Accordion ----------------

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
            pick("初始行数", lineLabels.mapIndexed { i, l -> Choice(l, i) }, linesIndex) { idx ->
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
        applySettingsExpanded(animate = false)
    }

    private fun toggleSettings() {
        settingsExpanded = !settingsExpanded
        applySettingsExpanded(animate = true)
    }

    private fun applySettingsExpanded(animate: Boolean) {
        if (animate) {
            TransitionManager.beginDelayedTransition(llLogControls)
        }
        llSettingRows.visibility = if (settingsExpanded) View.VISIBLE else View.GONE
        ivSettingsChevron.animate()
            .rotation(if (settingsExpanded) 90f else 0f)
            .setDuration(if (animate) 180L else 0L)
            .start()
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

    // ---------------- Fullscreen Scroll-Unroll Transition ----------------

    private fun updateFullscreenIcon() {
        btnFullscreen.setImageResource(
            if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen_enter
        )
        btnFullscreen.contentDescription = if (fullscreen) "退出全屏" else "全屏"
    }

    private fun exitFullscreenImmediately() {
        controlsAnimator?.cancel()
        fullscreen = false
        fullscreenAnimating = false
        llLogControls.visibility = View.VISIBLE
        llLogControls.alpha = 1f
        llLogControls.layoutParams = llLogControls.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        updateFullscreenIcon()
        (activity as? FullscreenHost)?.setChromeVisible(true)
    }

    private fun toggleFullscreen() {
        val enter = !fullscreen
        fullscreen = enter
        updateFullscreenIcon()
        (activity as? FullscreenHost)?.setChromeVisible(!enter)

        controlsAnimator?.cancel()
        fullscreenAnimating = true

        if (enter) {
            controlsExpandedHeight = llLogControls.height
            if (controlsExpandedHeight <= 0) {
                llLogControls.visibility = View.GONE
                fullscreenAnimating = false
                updateJumpButton()
                return
            }
            val startH = controlsExpandedHeight
            controlsAnimator = ValueAnimator.ofInt(startH, 0).apply {
                duration = 230L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    if (!isAdded || view == null) return@addUpdateListener
                    val h = anim.animatedValue as Int
                    llLogControls.layoutParams = llLogControls.layoutParams.apply { height = h }
                    llLogControls.alpha = (h.toFloat() / startH.toFloat()).coerceIn(0f, 1f)
                    llLogControls.requestLayout()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!isAdded || view == null) return
                        llLogControls.visibility = View.GONE
                        llLogControls.layoutParams = llLogControls.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        llLogControls.alpha = 1f
                        fullscreenAnimating = false
                        if (following) scrollToBottom() else updateJumpButton()
                    }
                })
                start()
            }
        } else {
            llLogControls.visibility = View.VISIBLE
            llLogControls.alpha = 0f
            val widthSpec = View.MeasureSpec.makeMeasureSpec(
                (llLogControls.parent as? View)?.width ?: resources.displayMetrics.widthPixels,
                View.MeasureSpec.AT_MOST
            )
            llLogControls.measure(widthSpec, View.MeasureSpec.UNSPECIFIED)
            val targetH = llLogControls.measuredHeight.coerceAtLeast(controlsExpandedHeight)
            llLogControls.layoutParams = llLogControls.layoutParams.apply { height = 0 }

            controlsAnimator = ValueAnimator.ofInt(0, targetH).apply {
                duration = 230L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    if (!isAdded || view == null) return@addUpdateListener
                    val h = anim.animatedValue as Int
                    llLogControls.layoutParams = llLogControls.layoutParams.apply { height = h }
                    llLogControls.alpha = if (targetH > 0) (h.toFloat() / targetH.toFloat()).coerceIn(0f, 1f) else 1f
                    llLogControls.requestLayout()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!isAdded || view == null) return
                        llLogControls.layoutParams = llLogControls.layoutParams.apply {
                            height = ViewGroup.LayoutParams.WRAP_CONTENT
                        }
                        llLogControls.alpha = 1f
                        fullscreenAnimating = false
                        if (following) scrollToBottom() else updateJumpButton()
                    }
                })
                start()
            }
        }
    }

    // ---------------- Log Loading ----------------

    /** Reset to a fresh baseline and load immediately (even when auto-refresh is enabled). */
    private fun reloadAll() {
        generation++
        loading = false
        offset = -1
        buffer.setLength(0)
        trimmed = false
        load()
        if (autoMs() > 0) startAuto()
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
            if (!isAdded || view == null) return@read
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
            renderLogAsync()
            renderInfo(sourceLabel, baselineLines)
        }
    }

    private fun renderLogAsync() {
        val oldY = svLog.scrollY
        val follow = following
        val prefix = if (trimmed) "…（较早日志已截断）\n" else ""
        val rawText = prefix + buffer.toString().ifBlank { "（空）" }
        val hGen = ++highlightGen
        val pal = palette

        Actions.compute({ LogHighlight.build(rawText, pal) }) { highlighted ->
            if (!isAdded || view == null || hGen != highlightGen) return@compute
            programmaticScroll = true
            tvLog.text = highlighted
            tvLog.post {
                if (!isAdded || view == null) return@post
                if (follow) {
                    svLog.fullScroll(View.FOCUS_DOWN)
                } else {
                    svLog.scrollTo(0, oldY.coerceAtMost(maxScroll()))
                }
                autoHandler.postDelayed({
                    if (!isAdded || view == null) return@postDelayed
                    updateJumpButton()
                    programmaticScroll = false
                }, 100L)
            }
        }
    }

    private fun scrollToBottom() {
        if (!isAdded || view == null) return
        programmaticScroll = true
        tvLog.post {
            if (!isAdded || view == null) return@post
            svLog.fullScroll(View.FOCUS_DOWN)
            autoHandler.postDelayed({
                if (!isAdded || view == null) return@postDelayed
                updateJumpButton()
                programmaticScroll = false
            }, 100L)
        }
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

    private fun renderInfo(
        sourceLabel: String = sources.getOrElse(sourceIndex) { "串口日志" },
        baselineLines: Int = lineCount()
    ) {
        if (lastAt.isEmpty()) return
        val sb = StringBuilder(sourceLabel)
        sb.append(" · 最近 ").append(baselineLines).append(" 行")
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
                "日志采用字节偏移增量读取：初始行数决定首次/重载基线，之后仅拉取新增字节。\n\n" +
                    "• 展开「日志设置」可切换串口/mDNS 日志、初始行数与自动刷新周期；\n" +
                    "• 上滑自动暂停跟随，滚回底部或点击「回到最新」恢复；\n" +
                    "• 点击日志面板右上角图标可平滑切换全屏阅读；\n" +
                    "• 语法着色在后台线程执行，仅高亮最近 8 万字符以保持流畅。"
            )
            .setPositiveButton("知道了", null)
            .show()
    }

    /** Share via FileProvider attachment to avoid Binder TransactionTooLargeException on large logs. */
    private fun share() {
        val text = tvLog.text.toString()
        val ctx = requireContext()
        try {
            val dir = File(ctx.cacheDir, "logs").apply { mkdirs() }
            val srcName = sourceKeys.getOrElse(sourceIndex) { "serial" }
            val outFile = File(dir, "haos_${srcName}.log")
            outFile.writeText(text, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "HAOS 日志 ($srcName)")
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "分享日志"))
        } catch (e: Exception) {
            tvLogInfo.text = "无法分享：${e.message}"
        }
    }

    companion object {
        private const val MAX_CHARS = 120_000
    }
}
