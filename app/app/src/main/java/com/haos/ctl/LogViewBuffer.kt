package com.haos.ctl

/**
 * Pure local log buffer state machine backing [LogsFragment].
 *
 * Guarantees:
 * - Zero-delta incremental refreshes return [Update.Noop] so the TextView is never touched.
 * - [clearLocalView] clears only in-memory display text while preserving [offset], so host
 *   log files are never modified and subsequent incremental refreshes only append new bytes.
 * - Head truncation reports [Update.Replace.removedHeadChars] and [Update.Replace.prevPrefixLen]
 *   so the UI can compensate scrollY accurately without jumping to top.
 */
class LogViewBuffer(private val maxChars: Int = DEFAULT_MAX_CHARS) {

    sealed class Update {
        /** No new bytes arrived; UI must not mutate TextView text. */
        object Noop : Update()

        /** Incremental text appended without head truncation or placeholder transition. */
        data class Append(val deltaText: String) : Update()

        /** Full text replacement required (initial baseline, reset, head truncation, or leaving empty/cleared state). */
        data class Replace(
            val rawText: String,
            val removedHeadChars: Int,
            val prevPrefixLen: Int,
            val newlyTrimmed: Boolean
        ) : Update()
    }

    private val buffer = StringBuilder()

    var offset: Long = -1L
        private set
    var trimmed: Boolean = false
        private set
    var clearedView: Boolean = false
        private set
    var lastDelta: Int = 0
        private set

    val length: Int get() = buffer.length
    val isEmpty: Boolean get() = buffer.isEmpty()

    fun text(): String = buffer.toString()

    fun displayText(): String = when {
        clearedView && buffer.isEmpty() -> CLEARED_PLACEHOLDER
        buffer.isBlank() -> HaosApp.str(R.string.logs_buf_empty, "(Empty)")
        trimmed -> TRUNCATED_PREFIX + buffer.toString()
        else -> buffer.toString()
    }

    /** Resets offset to -1 so the next load pulls a fresh baseline of N lines. */
    fun prepareReload() {
        offset = -1L
        buffer.setLength(0)
        trimmed = false
        clearedView = false
        lastDelta = 0
    }

    /** Clears only the local display buffer while keeping [offset] intact. */
    fun clearLocalView() {
        buffer.setLength(0)
        trimmed = false
        clearedView = true
        lastDelta = 0
    }

    /** Applies a [LogDelta] obtained using [requestedOffset] and describes the minimal UI update. */
    fun applyDelta(delta: LogDelta, requestedOffset: Long): Update {
        offset = delta.offset
        if (delta.reset || requestedOffset < 0L) {
            buffer.setLength(0)
            buffer.append(delta.text)
            trimmed = false
            clearedView = false
            lastDelta = 0
            if (buffer.length > maxChars) {
                buffer.delete(0, buffer.length - maxChars)
                trimmed = true
            }
            return Update.Replace(
                rawText = displayText(),
                removedHeadChars = 0,
                prevPrefixLen = 0,
                newlyTrimmed = false
            )
        }

        // Non-reset incremental fetch with zero new bytes: short-circuit without touching TextView!
        if (delta.text.isEmpty()) {
            lastDelta = 0
            return Update.Noop
        }

        val wasEmptyOrCleared = clearedView || buffer.isBlank()
        val wasTrimmed = trimmed
        val prevPrefixLen = if (wasTrimmed) TRUNCATED_PREFIX.length else 0

        clearedView = false
        lastDelta = delta.text.length
        buffer.append(delta.text)

        if (buffer.length > maxChars) {
            val drop = buffer.length - maxChars
            buffer.delete(0, drop)
            trimmed = true
            return Update.Replace(
                rawText = displayText(),
                removedHeadChars = drop,
                prevPrefixLen = prevPrefixLen,
                newlyTrimmed = !wasTrimmed
            )
        }

        if (wasEmptyOrCleared) {
            return Update.Replace(
                rawText = displayText(),
                removedHeadChars = 0,
                prevPrefixLen = 0,
                newlyTrimmed = false
            )
        }

        return Update.Append(delta.text)
    }

    companion object {
        const val DEFAULT_MAX_CHARS = 120_000
        val TRUNCATED_PREFIX: String
            get() = HaosApp.str(R.string.logs_buf_truncated, "…(earlier log lines trimmed)\n")
        val CLEARED_PLACEHOLDER: String
            get() = HaosApp.str(
                R.string.logs_buf_cleared,
                "Screen cleared (host log file untouched). Tap Refresh for new output or Reload to fetch baseline lines."
            )
    }
}
