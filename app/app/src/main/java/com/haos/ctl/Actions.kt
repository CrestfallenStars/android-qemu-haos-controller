package com.haos.ctl

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serializes mutating and serial-console shell actions so two screens (or boot
 * autostart + UI click) cannot invoke conflicting haosctl commands at once.
 */
object Actions {

    private const val TAG = "haos-action"
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "haos-action").apply { isDaemon = true }
    }
    private val readExec = Executors.newFixedThreadPool(3) { r ->
        Thread(r, "haos-read").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val busy = AtomicBoolean(false)

    fun isBusy(): Boolean = busy.get()

    fun run(
        label: String,
        block: () -> RootShell.Result,
        onDone: (RootShell.Result) -> Unit
    ): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        exec.execute {
            Log.d(TAG, "run: $label")
            val r = try {
                block()
            } catch (e: Exception) {
                RootShell.Result(-1, "", e.message ?: "exception")
            } finally {
                busy.set(false)
            }
            Log.d(TAG, "done: $label rc=${r.code}")
            main.post { onDone(r) }
        }
        return true
    }

    /** Queued background run (e.g. boot sequence) that shares the same exclusive executor. */
    fun enqueue(label: String, block: () -> Unit) {
        exec.execute {
            busy.set(true)
            Log.d(TAG, "enqueue: $label")
            try {
                block()
            } catch (e: Exception) {
                Log.w(TAG, "enqueue failed: $label", e)
            } finally {
                busy.set(false)
            }
        }
    }

    /** Pure read-only shell work (never touches guest serial console or mutates state). */
    fun read(
        label: String,
        block: () -> RootShell.Result,
        onDone: (RootShell.Result) -> Unit
    ) {
        readExec.execute {
            Log.d(TAG, "read: $label")
            val r = try {
                block()
            } catch (e: Exception) {
                RootShell.Result(-1, "", e.message ?: "exception")
            }
            Log.d(TAG, "read done: $label rc=${r.code}")
            main.post { onDone(r) }
        }
    }

    /** Run lightweight compute off the main thread (e.g. log regex highlighting). */
    fun <T> compute(block: () -> T, onDone: (T) -> Unit) {
        readExec.execute {
            val result = block()
            main.post { onDone(result) }
        }
    }
}
