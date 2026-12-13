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

/**
 * Lightweight, theme-aware multi-series Canvas sparkline/area chart for real-time
 * HAOS / QEMU / host performance telemetry.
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

    private var seriesList: List<Series> = emptyList()
    private var maxValue: Float = 100f
    private var unitSuffix: String = "%"
    private var gridColor: Int = Color.parseColor("#22888888")
    private var labelColor: Int = Color.parseColor("#888888")
    private var emptyText: String = "等待采样数据（每 10 秒更新）…"

    private val density = resources.displayMetrics.density

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10f * density
        textAlign = Paint.Align.LEFT
    }

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.5f * density
        textAlign = Paint.Align.CENTER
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

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val linePath = Path()
    private val fillPath = Path()

    fun setStyleColors(grid: Int, label: Int) {
        gridColor = grid
        labelColor = label
        invalidate()
    }

    fun setData(
        series: List<Series>,
        fixedMax: Float? = null,
        unit: String = "%",
        emptyPlaceholder: String = "等待采样数据（每 10 秒更新）…"
    ) {
        seriesList = series
        unitSuffix = unit
        emptyText = emptyPlaceholder
        maxValue = fixedMax ?: run {
            val peak = series.flatMap { it.values }.maxOrNull() ?: 100f
            val rounded = (ceil(peak / 256.0) * 256.0).toFloat()
            rounded.coerceAtLeast(256f)
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padTop = 8f * density
        val padBottom = 8f * density
        val padRight = 8f * density
        val labelW = 36f * density
        val plotLeft = labelW
        val plotRight = (w - padRight).coerceAtLeast(plotLeft + 1f)
        val plotTop = padTop
        val plotBottom = (h - padBottom).coerceAtLeast(plotTop + 1f)
        val plotW = plotRight - plotLeft
        val plotH = plotBottom - plotTop

        gridPaint.color = gridColor
        labelPaint.color = labelColor
        emptyPaint.color = labelColor

        // Horizontal reference lines at 100%, 50%, 0%
        val fracs = floatArrayOf(0f, 0.5f, 1f)
        val fm = labelPaint.fontMetrics
        val labelOffset = (fm.descent - fm.ascent) / 2f - fm.descent
        for (f in fracs) {
            val y = plotBottom - f * plotH
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)
            val v = maxValue * f
            canvas.drawText(formatAxis(v), 2f * density, y + labelOffset, labelPaint)
        }

        val maxPts = seriesList.maxOfOrNull { it.values.size } ?: 0
        if (maxPts == 0) {
            canvas.drawText(emptyText, plotLeft + plotW / 2f, plotTop + plotH / 2f + labelOffset, emptyPaint)
            return
        }

        // Draw series back-to-front so primary series sits cleanly on top
        for (s in seriesList.asReversed()) {
            val vals = s.values
            if (vals.isEmpty()) continue
            val n = vals.size
            val denom = (maxValue).coerceAtLeast(1f)

            if (n == 1) {
                val clamped = vals[0].coerceIn(0f, denom)
                val y = plotBottom - (clamped / denom) * plotH
                val x = plotRight - 4f * density
                linePaint.color = withAlpha(s.color, 90)
                canvas.drawLine(plotLeft, y, x, y, linePaint)
                drawEndpointDot(canvas, x, y, s.color)
                continue
            }

            linePath.reset()
            fillPath.reset()
            // Right-aligned window: newest point always anchors at plotRight
            val slotCount = (PerfHistoryStore.MAX_SAMPLES - 1).coerceAtLeast(n - 1)
            val stepX = if (n >= 12) plotW / slotCount else plotW / (n - 1)
            val startX = if (n >= 12) plotRight - stepX * (n - 1) else plotLeft

            var lastX = startX
            var lastY = plotBottom
            for (i in 0 until n) {
                val x = startX + i * stepX
                val clamped = vals[i].coerceIn(0f, denom)
                val y = plotBottom - (clamped / denom) * plotH
                if (i == 0) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, plotBottom)
                    fillPath.lineTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                lastX = x
                lastY = y
            }

            if (s.fillArea) {
                fillPath.lineTo(lastX, plotBottom)
                fillPath.close()
                fillPaint.shader = LinearGradient(
                    0f, plotTop, 0f, plotBottom,
                    withAlpha(s.color, 64),
                    withAlpha(s.color, 6),
                    Shader.TileMode.CLAMP
                )
                canvas.drawPath(fillPath, fillPaint)
            }

            linePaint.color = s.color
            canvas.drawPath(linePath, linePaint)
            drawEndpointDot(canvas, lastX, lastY, s.color)
        }
    }

    private fun drawEndpointDot(canvas: Canvas, x: Float, y: Float, color: Int) {
        dotPaint.color = withAlpha(color, 52)
        canvas.drawCircle(x, y, 5.5f * density, dotPaint)
        dotPaint.color = color
        canvas.drawCircle(x, y, 3f * density, dotPaint)
    }

    private fun formatAxis(v: Float): String {
        if (v <= 0.5f) return "0"
        return when (unitSuffix) {
            "%" -> "${v.toInt()}%"
            "MB" -> if (v >= 1024f) String.format("%.1fG", v / 1024f) else "${v.toInt()}M"
            else -> "${v.toInt()}$unitSuffix"
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)
}
