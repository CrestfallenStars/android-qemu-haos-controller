package com.haos.ctl

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Dark-canvas real-time telemetry chart featuring:
 * - True timestamp-based X-axis with configurable unit spacing (10s / 30s / 1m / 2m) & time labels
 * - Smart auto-zoomed Y-axis so small real-time fluctuations remain clearly visible
 * - Crisp visible vertices (折点) at every sample point + highlighted latest-value marker
 */
class PerfChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Series(
        val values: List<Float>,
        val color: Int,
        val fillArea: Boolean = true
    )

    data class YRange(val min: Float, val max: Float)

    private var timestampsMs: List<Long> = emptyList()
    private var seriesList: List<Series> = emptyList()
    private var xWindowSec: Int = 120
    private var xStepSec: Int = 30
    private var unitSuffix: String = "%"
    private var hardMaxCeiling: Float? = 100f
    private var emptyText: String = HaosApp.str(R.string.chart_waiting_samples, "Waiting for samples (every 10s)…")

    private val density = resources.displayMetrics.density

    private val bgCoreColor = Color.parseColor("#0F172A")
    private val gridColor = Color.parseColor("#26354B")
    private val axisBorderColor = Color.parseColor("#334155")
    private val labelColor = Color.parseColor("#94A3B8")

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        color = gridColor
        pathEffect = DashPathEffect(floatArrayOf(3.5f * density, 3.5f * density), 0f)
    }

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = axisBorderColor
    }

    private val yLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * density
        textAlign = Paint.Align.RIGHT
        color = labelColor
    }

    private val xLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9.5f * density
        textAlign = Paint.Align.CENTER
        color = labelColor
    }

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.5f * density
        textAlign = Paint.Align.CENTER
        color = labelColor
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val vertexFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val vertexStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }

    private val linePath = Path()
    private val fillPath = Path()

    fun setData(
        timestamps: List<Long>,
        series: List<Series>,
        windowSec: Int = 120,
        stepSec: Int = 30,
        unit: String = "%",
        hardCeiling: Float? = 100f,
        emptyPlaceholder: String = HaosApp.str(R.string.chart_waiting_samples, "Waiting for samples (every 10s)…")
    ) {
        timestampsMs = timestamps
        seriesList = series
        xWindowSec = windowSec.coerceAtLeast(30)
        xStepSec = stepSec.coerceIn(10, xWindowSec)
        unitSuffix = unit
        hardMaxCeiling = hardCeiling
        emptyText = emptyPlaceholder
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = 10f * density
        val padRight = 14f * density
        val yLabelAreaW = 42f * density
        val xLabelAreaH = 18f * density

        val plotLeft = yLabelAreaW
        val plotRight = (w - padRight).coerceAtLeast(plotLeft + 1f)
        val plotTop = padTop
        val plotBottom = (h - xLabelAreaH - 4f * density).coerceAtLeast(plotTop + 1f)
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        val latestAt = timestampsMs.lastOrNull()
        // Collect visible values within [latestAt - xWindowSec*1000, latestAt]
        val visibleValues = ArrayList<Float>()
        if (latestAt != null) {
            val minAt = latestAt - xWindowSec * 1000L - 5000L
            for (s in seriesList) {
                val n = minOf(s.values.size, timestampsMs.size)
                for (i in 0 until n) {
                    if (timestampsMs[i] >= minAt) visibleValues.add(s.values[i])
                }
            }
        }
        val yRange = computeYRange(visibleValues, unitSuffix, hardMaxCeiling)
        val ySpan = (yRange.max - yRange.min).coerceAtLeast(1f)

        // 1. Horizontal gridlines & Y-axis labels (top, mid, bottom)
        val yFm = yLabelPaint.fontMetrics
        val yTextMidOffset = (yFm.descent - yFm.ascent) / 2f - yFm.descent
        val fracs = floatArrayOf(0f, 0.5f, 1f)
        for (f in fracs) {
            val y = plotBottom - f * plotH
            canvas.drawLine(plotLeft, y, plotRight, y, if (f == 0f) axisPaint else gridPaint)
            val v = yRange.min + f * ySpan
            canvas.drawText(formatYAxis(v, unitSuffix), plotLeft - 6f * density, y + yTextMidOffset, yLabelPaint)
        }

        // 2. Vertical time gridlines & X-axis unit labels (e.g. -2m, -90s, -60s, -30s, 现在)
        val xBaselineY = plotBottom + 13f * density
        val tickCount = (xWindowSec / xStepSec).coerceAtLeast(1)
        var lastDrawnLabelLeft = Float.MAX_VALUE
        val minLabelGap = 6f * density
        for (k in 0..tickCount) {
            val secAgo = k * xStepSec
            if (secAgo > xWindowSec) break
            val fracFromRight = secAgo.toFloat() / xWindowSec.toFloat()
            val x = plotRight - fracFromRight * plotW
            canvas.drawLine(x, plotTop, x, plotBottom, if (k == 0 || secAgo == xWindowSec) axisPaint else gridPaint)

            val label = formatTimeOffset(secAgo)
            val textW = xLabelPaint.measureText(label)
            val drawX = when {
                k == 0 -> (x - textW / 2f).coerceAtLeast(plotLeft) + textW / 2f
                secAgo == xWindowSec -> (x - textW / 2f).coerceAtLeast(plotLeft) + textW / 2f
                else -> x
            }
            val labelRight = drawX + textW / 2f
            val labelLeft = drawX - textW / 2f
            if (labelRight + minLabelGap <= lastDrawnLabelLeft) {
                canvas.drawText(label, drawX, xBaselineY, xLabelPaint)
                lastDrawnLabelLeft = labelLeft
            }
        }

        if (latestAt == null || visibleValues.isEmpty()) {
            canvas.drawText(emptyText, plotLeft + plotW / 2f, plotTop + plotH / 2f + yTextMidOffset, emptyPaint)
            return
        }

        // 3. Draw series polylines + area fills + crisp vertices (折点)
        val windowMs = xWindowSec * 1000f
        for (s in seriesList.asReversed()) {
            val n = minOf(s.values.size, timestampsMs.size)
            if (n == 0) continue

            val ptsX = FloatArray(n)
            val ptsY = FloatArray(n)
            var count = 0
            for (i in 0 until n) {
                val ageMs = (latestAt - timestampsMs[i]).coerceAtLeast(0L).toFloat()
                if (ageMs > windowMs * 1.05f) continue
                val x = (plotRight - (ageMs / windowMs) * plotW).coerceIn(plotLeft, plotRight)
                val v = s.values[i].coerceIn(yRange.min, yRange.max)
                val y = plotBottom - ((v - yRange.min) / ySpan) * plotH
                ptsX[count] = x
                ptsY[count] = y
                count++
            }
            if (count == 0) continue

            if (count == 1) {
                // Single point: draw subtle horizontal reference guide to current vertex
                linePaint.color = withAlpha(s.color, 90)
                canvas.drawLine(plotLeft, ptsY[0], ptsX[0], ptsY[0], linePaint)
                drawLatestVertex(canvas, ptsX[0], ptsY[0], s.color)
                continue
            }

            linePath.reset()
            fillPath.reset()
            for (i in 0 until count) {
                val x = ptsX[i]
                val y = ptsY[i]
                if (i == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, plotBottom)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }

            if (s.fillArea) {
                fillPath.lineTo(ptsX[count - 1], plotBottom)
                fillPath.close()
                fillPaint.shader = LinearGradient(
                    0f, plotTop, 0f, plotBottom,
                    withAlpha(s.color, 72),
                    withAlpha(s.color, 6),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(fillPath, fillPaint)
            }

            linePaint.color = s.color
            canvas.drawPath(linePath, linePaint)

            // Draw crisp hollow-center vertex markers (折点) on every historical sample
            vertexFillPaint.color = bgCoreColor
            vertexStrokePaint.color = s.color
            val rInner = 2.4f * density
            for (i in 0 until count - 1) {
                canvas.drawCircle(ptsX[i], ptsY[i], rInner, vertexFillPaint)
                canvas.drawCircle(ptsX[i], ptsY[i], rInner, vertexStrokePaint)
            }
            // Highlighted latest vertex at right edge
            drawLatestVertex(canvas, ptsX[count - 1], ptsY[count - 1], s.color)
        }
    }

    private fun drawLatestVertex(canvas: Canvas, x: Float, y: Float, color: Int) {
        vertexFillPaint.color = withAlpha(color, 70)
        canvas.drawCircle(x, y, 6f * density, vertexFillPaint)
        vertexFillPaint.color = color
        canvas.drawCircle(x, y, 3.2f * density, vertexFillPaint)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    companion object {
        /**
         * Computes a smart auto-zoomed Y-axis range with comfortable padding so small live
         * variations are immediately visible instead of flattened against a 0..max ceiling.
         */
        fun computeYRange(values: List<Float>, unit: String, hardCeiling: Float?): YRange {
            if (values.isEmpty()) {
                return YRange(0f, hardCeiling ?: if (unit == "MB") 2048f else 100f)
            }
            val rawMin = values.minOrNull() ?: 0f
            val rawMax = values.maxOrNull() ?: 0f
            val rawSpan = (rawMax - rawMin).coerceAtLeast(0f)

            val minSpan = when (unit) {
                "%" -> 20f
                "MB" -> 256f
                "KB/m" -> 10f
                else -> 20f
            }
            val step = when (unit) {
                "%" -> 5f
                "MB" -> 128f
                "KB/m" -> 5f
                else -> 10f
            }

            val pad = maxOf(rawSpan * 0.25f, (minSpan - rawSpan).coerceAtLeast(0f) / 2f, step)
            var lo = (floor(((rawMin - pad) / step).toDouble()) * step).toFloat().coerceAtLeast(0f)
            var hi = (ceil(((rawMax + pad) / step).toDouble()) * step).toFloat()

            if (hardCeiling != null && rawMax <= hardCeiling) {
                if (hi > hardCeiling) {
                    hi = hardCeiling
                    lo = (hi - maxOf(minSpan, hi - lo)).coerceAtLeast(0f)
                    lo = (floor((lo / step).toDouble()) * step).toFloat().coerceAtLeast(0f)
                }
            }
            if (hi - lo < minSpan) {
                hi = lo + minSpan
                if (hardCeiling != null && hi > hardCeiling && rawMax <= hardCeiling) {
                    hi = hardCeiling
                    lo = (hi - minSpan).coerceAtLeast(0f)
                }
            }
            return YRange(lo, hi.coerceAtLeast(lo + step))
        }

        fun formatTimeOffset(secAgo: Int): String = when {
            secAgo <= 0 -> HaosApp.str(R.string.chart_now, "Now")
            secAgo % 60 == 0 -> "-${secAgo / 60}m"
            else -> "-${secAgo}s"
        }

        fun formatYAxis(v: Float, unit: String): String {
            val r = v.roundToInt()
            if (r <= 0) return if (unit == "%") "0%" else "0"
            return when (unit) {
                "%" -> "$r%"
                "MB" -> if (r >= 1024 && r % 256 == 0) {
                    val g = r / 1024f
                    if (r % 1024 == 0) "${r / 1024}G" else String.format("%.1fG", g)
                } else {
                    "${r}M"
                }
                "KB/m" -> if (r >= 1000) String.format("%.1fM", r / 1024f) else "${r}K"
                else -> "$r$unit"
            }
        }
    }
}
