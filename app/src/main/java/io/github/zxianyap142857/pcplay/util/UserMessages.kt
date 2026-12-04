package io.github.zxianyap142857.pcplay.util

import io.github.zxianyap142857.pcplay.BuildConfig
import java.io.FileNotFoundException
import java.io.IOException

/** An error whose message is already safe and friendly to show to the user. */
class UserFacingException(message: String) : Exception(message)

/**
 * Turns any error into a short sentence for the screen. Release builds never
 * show stack traces or internal messages; debug builds add the error type and
 * message to help testing.
 */
object UserMessages {
    fun forError(action: String, error: Throwable): String {
        val friendly = when (error) {
            is UserFacingException -> error.message ?: "Something went wrong."
            is SecurityException -> "PCPlay no longer has access to that location. Pick it again."
            is FileNotFoundException -> "A file could not be found. If the game is on a USB drive, check it is connected."
            is IOException -> "Could not read or write the files. Check the storage and free space, then try again."
            else -> "Something went wrong."
        }
        val base = "$action failed. $friendly"
        return if (BuildConfig.DEBUG) "$base\n[debug] ${error.javaClass.simpleName}: ${error.message}" else base
    }
}
