package com.haos.ctl

import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Serializes shell actions so two screens cannot run haosctl at the same time. */
object Actions {

    private const val TAG = "haos-action"
    private val exec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "haos-action").apply { isDaemon = true }
    }
    private val readExec = Executors.newCachedThreadPool { r ->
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
            }
            Log.d(TAG, "done: $label rc=${r.code}")
            busy.set(false)
            main.post { onDone(r) }
        }
        return true
    }

    /** Read-only shell work: runs concurrently, never blocks a mutating action. */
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
}
