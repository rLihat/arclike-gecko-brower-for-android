package com.example.geckobrowser.ui

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * In-app crash dump. Chains to the previous uncaught-exception handler
 * (never swallows), records a ring buffer of app logs, captures the full
 * app stack + cause chain + a read-only horiZen motion snapshot, and writes
 * `last-crash.txt`. Diagnostic only; nothing is hidden.
 *
 * Fetch without `adb logcat`:
 *   adb pull /sdcard/Android/data/com.example.geckobrowser/files/last-crash.txt .
 *   adb exec-out run-as com.example.geckobrowser cat files/last-crash.txt > last-crash.txt
 */
object CrashLog {
    private const val MAX = 200
    private val lock = Any()
    private val buffer = ArrayDeque<String>()

    @Volatile
    private var appContext: Context? = null

    /** Read-only horiZen state supplied by the UI; called inside try/catch. */
    @Volatile
    var motionSnapshot: (() -> String)? = null

    private var previous: Thread.UncaughtExceptionHandler? = null

    fun install(ctx: Context) {
        appContext = ctx.applicationContext
        if (previous != null) return
        previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                dump(ctx.applicationContext, thread, throwable)
            } catch (_: Throwable) {
                // never block the original crash
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun log(tag: String, msg: String) {
        synchronized(lock) {
            buffer.addLast("${ts()} $tag: $msg")
            while (buffer.size > MAX) buffer.pollFirst()
        }
        Log.d("HZ", "[$tag] $msg")
    }

    fun note(msg: String) = log("note", msg)

    fun snapshot(): String = synchronized(lock) { buffer.joinToString("\n") }

    /** Where the dump is written (app-external; adb-pullable). */
    fun file(ctx: Context): File {
        val base = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(base, "last-crash.txt")
    }

    fun read(ctx: Context): String? = try {
        val f = file(ctx)
        if (f.exists()) f.readText() else null
    } catch (_: Throwable) { null }

    fun dump(ctx: Context, thread: Thread, t: Throwable): File {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        val motion = try {
            motionSnapshot?.invoke() ?: "(no motion snapshot registered)"
        } catch (e: Throwable) {
            "motion snapshot error: $e"
        }
        val text = buildString {
            appendLine("horiZen crash dump")
            appendLine("time=${ts()}")
            appendLine("thread=${thread.name} id=${thread.id}")
            appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT}")
            appendLine("versionName=${versionName(ctx)}")
            appendLine("package=${ctx.packageName}")
            appendLine()
            appendLine("=== motion state (read-only) ===")
            appendLine(motion)
            appendLine()
            appendLine("=== exception ===")
            appendLine(t.toString())
            appendLine("message=${t.message ?: ""}")
            appendLine(sw.toString())
            var cause = t.cause
            while (cause != null) {
                appendLine("caused by: $cause")
                appendLine(cause.stackTraceToString())
                cause = cause.cause
            }
            appendLine()
            appendLine("=== recent app log (max $MAX) ===")
            appendLine(snapshot())
        }
        val f = file(ctx)
        f.parentFile?.mkdirs()
        f.writeText(text)
        // App-private copy for `run-as` on debuggable builds.
        try { File(ctx.filesDir, "last-crash.txt").writeText(text) } catch (_: Throwable) {}
        Log.e("HZ", "crash dumped to ${f.absolutePath}")
        return f
    }

    private fun versionName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    } catch (_: Throwable) { "?" }

    private fun ts(): String = try {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
    } catch (_: Throwable) { System.currentTimeMillis().toString() }
}
