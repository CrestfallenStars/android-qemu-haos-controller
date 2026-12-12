package com.haos.ctl

import android.text.Spannable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan

/**
 * 给日志正文上一层克制的「终端主题」着色，只区分四类结构：
 * 时间戳、日志级别、已知进程名、HTTP 状态码。
 * 其余内容保持面板默认色，避免整屏彩虹。
 *
 * 只给尾部 [MAX_CHARS] 个字符上色：日志最多保留 12 万字符，
 * 很早的历史很少回看，头部保持纯文本可以让每次刷新都很快。
 */
object LogHighlight {

    private const val MAX_CHARS = 80_000
    private const val MAX_SPANS = 6_000

    private val TS_BRACKET = Regex("""\[\d+(?:\.\d+)?\]""")
    private val TS_CLOCK = Regex("""\d{2}:\d{2}:\d{2}[,.]\d{3}""")
    private val LEVEL = Regex(
        """\b(ERROR|FATAL|CRITICAL|WARN|WARNING|INFO|DEBUG|TRACE|""" +
            """error|fatal|critical|warn|warning|info|debug|trace)\b"""
    )
    private val PROC = Regex(
        """\b(homeassistant|supervisor|hassio_dns|hassio_supervisor|systemd-resolved|""" +
            """systemd-journald|qemu-system-aarch64|hk_mdns|containerd|dockerd)\b"""
    )
    private val HTTP_STATUS = Regex(
        """"(?:GET|POST|PUT|DELETE|HEAD|OPTIONS)\s+[^"]*"\s+([1-5]\d{2})\b"""
    )

    class Palette(
        val timestamp: Int,
        val info: Int,
        val warn: Int,
        val error: Int,
        val process: Int,
        val http: Int
    )

    fun build(text: String, p: Palette): CharSequence {
        if (text.isEmpty()) return text
        val ss = SpannableString(text)
        val floor = if (text.length > MAX_CHARS) text.length - MAX_CHARS else 0
        var spans = 0

        fun paint(first: Int, last: Int, color: Int) {
            if (spans >= MAX_SPANS || first < floor) return
            if (first < 0 || last >= text.length || first > last) return
            ss.setSpan(
                ForegroundColorSpan(color), first, last + 1,
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            spans++
        }

        TS_BRACKET.findAll(text).forEach { paint(it.range.first, it.range.last, p.timestamp) }
        TS_CLOCK.findAll(text).forEach { paint(it.range.first, it.range.last, p.timestamp) }

        LEVEL.findAll(text).forEach { m ->
            val color = when (m.value.uppercase()) {
                "ERROR", "FATAL", "CRITICAL" -> p.error
                "WARN", "WARNING" -> p.warn
                "INFO" -> p.info
                else -> p.timestamp
            }
            paint(m.range.first, m.range.last, color)
        }

        PROC.findAll(text).forEach { paint(it.range.first, it.range.last, p.process) }

        HTTP_STATUS.findAll(text).forEach { m ->
            val g = m.groups[1] ?: return@forEach
            paint(g.range.first, g.range.last, p.http)
        }

        return ss
    }
}
