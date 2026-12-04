package io.github.zxianyap142857.pcplay.util

import android.util.Log
import io.github.zxianyap142857.pcplay.BuildConfig

/**
 * Logging that only speaks in debug builds. Release builds write nothing to
 * the system log, so file names and paths never leak there.
 */
object AppLog {
    private const val TAG = "PCPlay"

    fun d(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message)
    }

    fun w(message: String, error: Throwable? = null) {
        if (BuildConfig.DEBUG) Log.w(TAG, message, error)
    }
}
