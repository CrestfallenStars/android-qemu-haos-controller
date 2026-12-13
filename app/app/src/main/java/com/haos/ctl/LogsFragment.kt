package com.haos.ctl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Incremental log viewer with:
 * - Zero-delta short-circuit & OnPreDrawListener scroll anchoring (never jumps to top)
 * - Synchronized ValueAnimator accordion & fullscreen transitions (zero button clipping/gaps)
 * - Unified dark corner icon buttons for fullscreen & scroll-to-latest
 * - Local-only "清空" that preserves byte offset without touching host log files
 * - Off-main-thread syntax highlighting via [Actions.compute]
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
    private lateinit var btnClear: MaterialButton
    private lateinit var btnFullscreen: ImageButton
    private lateinit var btnJumpLatest: ImageButton
    private lateinit var svLog: ScrollView

    private val sourceKeys = listOf("serial", "mdns")
    private val lineValues = listOf(100, 200, 500, 1000)
    private val autoValues = listOf(0, 3000, 5000, 10000)

    private fun sourceLabels(): List<String> = listOf(
        getString(R.string.logs_src_serial),
        getString(R.string.logs_src_mdns)
    )

    private fun lineLabels(): List<String> = lineValues.map { getString(R.string.logs_lines_fmt, it) }

    private fun autoChoices(): List<Choice> = listOf(
        Choice(getString(R.string.common_off), 0),
        Choice(getString(R.string.logs_auto_sec, 3), 3000),
        Choice(getString(R.string.logs_auto_sec, 5), 5000),
        Choice(getString(R.string.logs_auto_sec, 10), 10000)
    )

    private var sourceIndex = 0
    private var linesIndex = 1
    private var autoIndex = 0

    private val autoHandler = Handler(Looper.getMainLooper())
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val logBuf = LogViewBuffer()

    private lateinit var palette: LogHighlight.Palette

    private var generation = 0
    private var highlightGen = 0
    private var loading = false
    private var programmaticScroll = false
    private var userTouchingScroll = false
    private var following = true
    private var fullscreen = false
    private var fullscreenAnimating = false
    private var controlsExpandedHeight = 0
    private var controlsAnimator: ValueAnimator? = null
    private var settingsAnimator: ValueAnimator? = null
    private var settingsExpanded = false
    private var jumpBtnVisible = false
    private var pendingPreDraw: ViewTreeObserver.OnPreDrawListener? = null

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

    @SuppressLint("ClickableViewAccessibility")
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
        btnClear = view.findViewById(R.id.btnClear)
        btnFullscreen = view.findViewById(R.id.btnFullscreen)
        btnJumpLatest = view.findViewById(R.id.btnJumpLatest)
        svLog = view.findViewById(R.id.svLog)

        TypographyApplier.markMonospace(tvLog)

        palette = LogHighlight.Palette(
            timestamp = ContextCompat.getColor(requireContext(), R.color.log_ts),
            info = ContextCompat.getColor(requireContext(), R.color.log_info),
            warn = ContextCompat.getColor(requireContext(), R.color.log_warn),
            error = ContextCompat.getColor(requireContext(), R.color.log_error),
            process = ContextCompat.getColor(requireContext(), R.color.log_proc),
            http = ContextCompat.getColor(requireContext(), R.color.log_http)
        )

        logBuf.prepareReload()
        generation++

        bindRows(view)

        btnJumpLatest.setOnClickListener {
            following = true
            scrollToBottom()
        }
        svLog.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> userTouchingScroll = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> userTouchingScroll = false
            }
            false
        }
        svLog.setOnScrollChangeListener { _, _, _, _, _ ->
            if (!programmaticScroll && !fullscreenAnimating) {
                following = atBottom()
            }
            if (!fullscreenAnimating) updateJumpButton()
        }
        btnRefresh.setOnClickListener { load() }
        btnReload.setOnClickListener { reloadAll() }
        btnClear.setOnClickListener { clearLocalView() }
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
        clearPendingPreDraw()
        settingsAnimator?.cancel()
        settingsAnimator = null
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

    // ---------------- Settings Accordion (ValueAnimator) ----------------

    private fun bindRows(view: View) {
        view.findViewById<View>(R.id.rowSource).setOnClickListener {
            val labels = sourceLabels()
            pick(getString(R.string.logs_lbl_source), labels.mapIndexed { i, s -> Choice(s, i) }, sourceIndex) { idx ->
                if (idx != sourceIndex) {
                    sourceIndex = idx
                    tvSourceValue.text = labels[idx]
                    updateConfigSummary()
                    reloadAll()
                }
            }
        }
        view.findViewById<View>(R.id.rowLines).setOnClickListener {
            val labels = lineLabels()
            pick(getString(R.string.logs_lbl_lines), labels.mapIndexed { i, l -> Choice(l, i) }, linesIndex) { idx ->
                if (idx != linesIndex) {
                    linesIndex = idx
                    tvLinesValue.text = labels[idx]
                    updateConfigSummary()
                    reloadAll()
                }
            }
        }
        view.findViewById<View>(R.id.rowAuto).setOnClickListener {
            val choices = autoChoices()
            pick(getString(R.string.logs_lbl_auto), choices, autoIndex) { idx ->
                autoIndex = idx
                tvAutoValue.text = choices[idx].label
                if (autoMs() > 0) startAuto() else stopAuto()
                updateConfigSummary()
                renderInfo()
            }
        }
        tvSourceValue.text = sourceLabels()[sourceIndex]
        tvLinesValue.text = lineLabels()[linesIndex]
        tvAutoValue.text = autoChoices()[autoIndex].label
        view.findViewById<View>(R.id.rowSettingsHeader).setOnClickListener { toggleSettings() }
        applySettingsExpanded(animate = false)
    }

    private fun toggleSettings() {
        settingsExpanded = !settingsExpanded
        applySettingsExpanded(animate = true)
    }

    private fun measureSettingRowsHeight(): Int {
        val availWidth = (llLogControls.width - llLogControls.paddingStart - llLogControls.paddingEnd)
            .takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels - dp(56))
        val wSpec = View.MeasureSpec.makeMeasureSpec(availWidth.coerceAtLeast(0), View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        llSettingRows.measure(wSpec, hSpec)
        return llSettingRows.measuredHeight
    }

    private fun applySettingsExpanded(animate: Boolean) {
        settingsAnimator?.cancel()
        settingsAnimator = null
        ivSettingsChevron.animate().cancel()
        updateConfigSummary()

        if (!animate) {
            llSettingRows.visibility = if (settingsExpanded) View.VISIBLE else View.GONE
            llSettingRows.alpha = 1f
            llSettingRows.layoutParams = llSettingRows.layoutParams.apply {
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
            ivSettingsChevron.rotation = if (settingsExpanded) 90f else 0f
            return
        }

        val fullH = measureSettingRowsHeight().coerceAtLeast(1)
        val startH = if (llSettingRows.visibility == View.VISIBLE) llSettingRows.height else 0
        val endH = if (settingsExpanded) fullH else 0

        if (settingsExpanded && llSettingRows.visibility != View.VISIBLE) {
            llSettingRows.layoutParams = llSettingRows.layoutParams.apply { height = 0 }
            llSettingRows.alpha = 0f
            llSettingRows.visibility = View.VISIBLE
        }

        ivSettingsChevron.animate()
            .rotation(if (settingsExpanded) 90f else 0f)
            .setDuration(ANIM_MS)
            .setInterpolator(FastOutSlowInInterpolator())
            .start()

        if (startH == endH) {
            finishAccordionState()
            return
        }

        val targetExpanded = settingsExpanded
        settingsAnimator = ValueAnimator.ofInt(startH, endH).apply {
            duration = ANIM_MS
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                if (!isAdded || view == null) return@addUpdateListener
                val h = anim.animatedValue as Int
                llSettingRows.layoutParams = llSettingRows.layoutParams.apply { height = h }
                llSettingRows.alpha = (h.toFloat() / fullH.toFloat()).coerceIn(0f, 1f)
                llSettingRows.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || !isAdded || view == null) return
                    if (settingsExpanded == targetExpanded) {
                        finishAccordionState()
                    }
                }
            })
            start()
        }
    }

    private fun finishAccordionState() {
        if (!settingsExpanded) {
            llSettingRows.visibility = View.GONE
        }
        llSettingRows.alpha = 1f
        llSettingRows.layoutParams = llSettingRows.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        llSettingRows.requestLayout()
    }

    private fun updateConfigSummary() {
        val auto = if (autoMs() > 0) {
            getString(R.string.logs_summary_auto, autoChoices()[autoIndex].label)
        } else {
            getString(R.string.logs_summary_manual)
        }
        tvConfigSummary.text = getString(
            R.string.logs_config_summary,
            sourceLabels()[sourceIndex],
            lineValues[linesIndex],
            auto
        )
    }

    private fun pick(title: String, choices: List<Choice>, checkedIndex: Int, onPick: (Int) -> Unit) {
        val labels = choices.map { it.label }.toTypedArray()
        alertDialogBuilder()
            .setTitle(title)
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                dialog.dismiss()
                onPick(which)
            }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun autoMs(): Int = autoValues.getOrElse(autoIndex) { 0 }
    private fun autoEnabled(): Boolean = autoMs() > 0 && isAdded && !isHidden

    private fun startAuto() {
        autoHandler.removeCallbacks(autoTick)
        if (!autoEnabled()) return
        autoHandler.postDelayed(autoTick, autoMs().toLong())
    }

    private fun stopAuto() = autoHandler.removeCallbacks(autoTick)
    private fun lineCount(): Int = lineValues.getOrElse(linesIndex) { 200 }

    // ---------------- Synchronized Fullscreen Transition ----------------

    private fun updateFullscreenIcon() {
        btnFullscreen.setImageResource(
            if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen_enter
        )
        btnFullscreen.contentDescription = getString(
            if (fullscreen) R.string.logs_cd_exit_fullscreen else R.string.logs_cd_fullscreen
        )
    }

    private fun exitFullscreenImmediately() {
        controlsAnimator?.cancel()
        controlsAnimator = null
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
        controlsAnimator = null
        fullscreenAnimating = true

        val startH = if (llLogControls.visibility == View.VISIBLE) llLogControls.height else 0
        val targetH: Int
        if (enter) {
            if (startH > 0) controlsExpandedHeight = startH
            targetH = 0
        } else {
            llLogControls.visibility = View.VISIBLE
            val parentW = ((llLogControls.parent as? View)?.let { it.width - it.paddingStart - it.paddingEnd }
                ?.takeIf { it > 0 }) ?: (resources.displayMetrics.widthPixels - dp(28))
            val widthSpec = View.MeasureSpec.makeMeasureSpec(parentW, View.MeasureSpec.EXACTLY)
            llLogControls.measure(widthSpec, View.MeasureSpec.UNSPECIFIED)
            targetH = llLogControls.measuredHeight.coerceAtLeast(controlsExpandedHeight)
            if (startH == 0) {
                llLogControls.alpha = 0f
                llLogControls.layoutParams = llLogControls.layoutParams.apply { height = 0 }
            }
        }

        val denom = maxOf(startH, targetH, 1).toFloat()
        if (startH == targetH) {
            finishFullscreenState(enter)
            return
        }

        controlsAnimator = ValueAnimator.ofInt(startH, targetH).apply {
            duration = ANIM_MS
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                if (!isAdded || view == null) return@addUpdateListener
                val h = anim.animatedValue as Int
                llLogControls.layoutParams = llLogControls.layoutParams.apply { height = h }
                llLogControls.alpha = (h.toFloat() / denom).coerceIn(0f, 1f)
                llLogControls.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled || !isAdded || view == null) return
                    finishFullscreenState(enter)
                }
            })
            start()
        }
    }

    private fun finishFullscreenState(enter: Boolean) {
        if (enter) {
            llLogControls.visibility = View.GONE
        }
        llLogControls.layoutParams = llLogControls.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        llLogControls.alpha = 1f
        llLogControls.requestLayout()
        fullscreenAnimating = false
        if (following) scrollToBottom() else updateJumpButton()
    }

    // ---------------- Log Loading & Local Clear ----------------

    /** Clears only App-side display & buffer; keeps byte offset intact and never touches host files. */
    private fun clearLocalView() {
        generation++
        highlightGen++
        loading = false
        btnRefresh.isEnabled = true
        btnReload.isEnabled = true
        logBuf.clearLocalView()
        following = true
        lastAt = timeFmt.format(Date())
        clearPendingPreDraw()
        programmaticScroll = true
        tvLog.setText(LogViewBuffer.CLEARED_PLACEHOLDER, TextView.BufferType.EDITABLE)
        svLog.scrollTo(0, 0)
        programmaticScroll = false
        setJumpButtonShown(false, animate = true)
        tvLogInfo.text = getString(R.string.logs_cleared_info, lastAt)
    }

    /** Reset to a fresh baseline and load immediately (even when auto-refresh is enabled). */
    private fun reloadAll() {
        generation++
        highlightGen++
        loading = false
        logBuf.prepareReload()
        following = true
        load()
        if (autoMs() > 0) startAuto()
    }

    private fun load() {
        if (loading) return
        val gen = generation
        val which = sourceKeys.getOrElse(sourceIndex) { "serial" }
        val sourceLabel = sourceLabels().getOrElse(sourceIndex) { which }
        val baselineLines = lineCount()
        val useOffset = logBuf.offset
        loading = true
        btnRefresh.isEnabled = false
        btnReload.isEnabled = false
        if (useOffset < 0 && autoMs() == 0) tvLogInfo.text = getString(R.string.common_loading)

        val label = if (useOffset < 0) "logs-reload" else "logs-tail"
        Actions.read(label, { HaosCtl.logTail(which, useOffset, baselineLines) }) { r ->
            if (gen != generation) return@read
            loading = false
            if (!isAdded || view == null) return@read
            btnRefresh.isEnabled = true
            btnReload.isEnabled = true

            val d = if (r.ok) LogDelta.parse(r.out) else null
            if (d == null) {
                tvLogInfo.text = getString(R.string.common_read_failed, r.code, r.text().take(500))
                return@read
            }

            lastAt = timeFmt.format(Date())
            val update = logBuf.applyDelta(d, useOffset)
            when (update) {
                LogViewBuffer.Update.Noop -> {
                    // Zero-delta short-circuit: never touch tvLog.text so scroll/selection stays untouched
                    renderInfo(sourceLabel, baselineLines)
                }
                is LogViewBuffer.Update.Append -> {
                    appendLogAsync(update.deltaText)
                    renderInfo(sourceLabel, baselineLines)
                }
                is LogViewBuffer.Update.Replace -> {
                    replaceLogAsync(update)
                    renderInfo(sourceLabel, baselineLines)
                }
            }
        }
    }

    /** Highlights only newly appended chunk and appends to Editable buffer without resetting scroll/selection. */
    private fun appendLogAsync(deltaText: String) {
        val hGen = ++highlightGen
        val pal = palette
        Actions.compute({ LogHighlight.build(deltaText, pal) }) { highlightedDelta ->
            if (!isAdded || view == null || hGen != highlightGen) return@compute
            val follow = following
            val liveY = svLog.scrollY
            applyTextPreservingScroll(follow = follow, targetScrollY = liveY) {
                tvLog.append(highlightedDelta)
            }
        }
    }

    /** Highlights full text off-main-thread and restores scrollY (with head-truncation compensation) in OnPreDraw. */
    private fun replaceLogAsync(update: LogViewBuffer.Update.Replace) {
        val hGen = ++highlightGen
        val pal = palette
        Actions.compute({ LogHighlight.build(update.rawText, pal) }) { highlighted ->
            if (!isAdded || view == null || hGen != highlightGen) return@compute
            val follow = following
            val liveY = svLog.scrollY
            val removedPx = estimateRemovedHeadPx(
                removedHeadChars = update.removedHeadChars,
                prevPrefixLen = update.prevPrefixLen,
                newlyTrimmed = update.newlyTrimmed
            )
            val targetY = (liveY - removedPx).coerceAtLeast(0)
            applyTextPreservingScroll(follow = follow, targetScrollY = targetY) {
                tvLog.setText(highlighted, TextView.BufferType.EDITABLE)
            }
        }
    }

    private fun estimateRemovedHeadPx(
        removedHeadChars: Int,
        prevPrefixLen: Int,
        newlyTrimmed: Boolean
    ): Int {
        if (removedHeadChars <= 0) return 0
        val layout = tvLog.layout ?: return 0
        val totalLen = tvLog.length()
        if (totalLen <= 0) return 0
        val endOffset = (prevPrefixLen + removedHeadChars).coerceIn(0, totalLen)
        val endLine = layout.getLineForOffset(endOffset)
        val removedTopPx = layout.getLineTop(endLine)
        // If the single-line truncation banner is newly added at line 0, account for its height
        val bannerPx = if (newlyTrimmed && layout.lineCount > 0) layout.getLineBottom(0) - layout.getLineTop(0) else 0
        return (removedTopPx - bannerPx).coerceAtLeast(0)
    }

    /**
     * Mutates [tvLog] while blocking descendant focus requests (preventing selectable TextView's
     * bringPointIntoView(0) scroll jump) and synchronously restores scroll in OnPreDraw before draw.
     */
    private fun applyTextPreservingScroll(
        follow: Boolean,
        targetScrollY: Int,
        mutateText: () -> Unit
    ) {
        clearPendingPreDraw()
        programmaticScroll = true
        val prevFocusability = svLog.descendantFocusability
        svLog.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        if (tvLog.hasFocus()) tvLog.clearFocus()

        mutateText()

        val vto = svLog.viewTreeObserver
        if (!vto.isAlive) {
            svLog.descendantFocusability = prevFocusability
            programmaticScroll = false
            return
        }
        val listener = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                clearPendingPreDraw()
                if (isAdded && view != null) {
                    if (!userTouchingScroll) {
                        val destY = if (follow) maxScroll() else targetScrollY.coerceAtMost(maxScroll())
                        svLog.scrollTo(0, destY)
                    }
                    svLog.descendantFocusability = prevFocusability
                    programmaticScroll = false
                    updateJumpButton()
                }
                return true
            }
        }
        pendingPreDraw = listener
        vto.addOnPreDrawListener(listener)
    }

    private fun clearPendingPreDraw() {
        val old = pendingPreDraw ?: return
        pendingPreDraw = null
        if (::svLog.isInitialized && svLog.viewTreeObserver.isAlive) {
            svLog.viewTreeObserver.removeOnPreDrawListener(old)
        }
    }

    private fun scrollToBottom() {
        if (!isAdded || view == null) return
        programmaticScroll = true
        svLog.post {
            if (!isAdded || view == null) return@post
            svLog.scrollTo(0, maxScroll())
            programmaticScroll = false
            updateJumpButton()
        }
    }

    private fun atBottom(): Boolean {
        if (!isAdded || view == null) return true
        val contentH = tvLog.height + svLog.paddingTop + svLog.paddingBottom
        return svLog.scrollY + svLog.height >= contentH - dp(16)
    }

    private fun maxScroll(): Int {
        val contentH = tvLog.height + svLog.paddingTop + svLog.paddingBottom
        return (contentH - svLog.height).coerceAtLeast(0)
    }

    private fun updateJumpButton() {
        if (!isAdded || view == null) return
        val canScroll = maxScroll() > dp(8)
        setJumpButtonShown(canScroll && !following, animate = true)
    }

    private fun setJumpButtonShown(show: Boolean, animate: Boolean) {
        if (show == jumpBtnVisible && (show == (btnJumpLatest.visibility == View.VISIBLE))) return
        jumpBtnVisible = show
        btnJumpLatest.animate().cancel()
        if (!animate) {
            btnJumpLatest.alpha = if (show) 1f else 0f
            btnJumpLatest.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        if (show) {
            if (btnJumpLatest.visibility != View.VISIBLE) {
                btnJumpLatest.alpha = 0f
                btnJumpLatest.visibility = View.VISIBLE
            }
            btnJumpLatest.animate()
                .alpha(1f)
                .setDuration(150L)
                .setListener(null)
                .start()
        } else {
            if (btnJumpLatest.visibility != View.VISIBLE) return
            btnJumpLatest.animate()
                .alpha(0f)
                .setDuration(150L)
                .setListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled && !jumpBtnVisible) {
                            btnJumpLatest.visibility = View.GONE
                            btnJumpLatest.alpha = 1f
                        }
                    }
                })
                .start()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun renderInfo(
        sourceLabel: String = sourceLabels().getOrElse(sourceIndex) { getString(R.string.logs_src_serial) },
        baselineLines: Int = lineCount()
    ) {
        if (lastAt.isEmpty()) return
        if (logBuf.clearedView && logBuf.isEmpty) {
            tvLogInfo.text = getString(R.string.logs_cleared_info, lastAt)
            return
        }
        val sb = StringBuilder(sourceLabel)
        sb.append(getString(R.string.logs_info_lines, baselineLines))
        if (logBuf.lastDelta > 0) sb.append(getString(R.string.logs_info_delta, logBuf.lastDelta))
        if (logBuf.trimmed) sb.append(getString(R.string.logs_info_trimmed))
        sb.append(getString(R.string.logs_info_total, logBuf.length, lastAt))
        val choices = autoChoices()
        val auto = choices.getOrElse(autoIndex) { choices[0] }
        if (auto.value > 0) sb.append(getString(R.string.logs_info_auto, auto.label))
        tvLogInfo.text = sb.toString()
    }

    private fun showHelp() {
        alertDialogBuilder()
            .setTitle(R.string.logs_help_title)
            .setMessage(R.string.logs_help_body)
            .setPositiveButton(R.string.common_got_it, null)
            .show()
    }

    /** Share via FileProvider attachment; gracefully refuses when local buffer is empty. */
    private fun share() {
        val ctx = requireContext()
        if (logBuf.isEmpty) {
            val emptyMsg = getString(R.string.logs_nothing_to_share)
            Toast.makeText(ctx, emptyMsg, Toast.LENGTH_SHORT).show()
            tvLogInfo.text = emptyMsg
            return
        }
        val text = logBuf.text()
        try {
            val dir = File(ctx.cacheDir, "logs").apply { mkdirs() }
            val srcName = sourceKeys.getOrElse(sourceIndex) { "serial" }
            val outFile = File(dir, "haos_${srcName}.log")
            outFile.writeText(text, Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.logs_share_subject, srcName))
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.logs_share_chooser)))
        } catch (e: Exception) {
            tvLogInfo.text = getString(R.string.logs_share_failed, e.message.orEmpty())
        }
    }

    companion object {
        private const val ANIM_MS = 220L
    }
}
