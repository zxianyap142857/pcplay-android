package io.github.zxianyap142857.pcplay.util

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Saves the details of a crash to a private file on this phone only, so the
 * next start can tell the user what happened without showing a stack trace.
 * Nothing is uploaded; the app has no internet permission.
 */
object CrashRecorder {
    private const val DIR = "crash"
    private const val FILE = "last-crash.txt"
    private const val MAX_CHARS = 16_000

    fun install(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val file = crashFile(appContext)
                file.parentFile?.mkdirs()
                file.writeText(
                    "time=${System.currentTimeMillis()}\nthread=${thread.name}\n" + sw.toString().take(MAX_CHARS),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    fun hasCrash(context: Context): Boolean = crashFile(context).exists()

    /** Full details, for debug builds only. */
    fun details(context: Context): String? = runCatching { crashFile(context).readText() }.getOrNull()

    fun clear(context: Context) {
        crashFile(context).delete()
    }

    private fun crashFile(context: Context) = File(File(context.filesDir, DIR), FILE)
}
