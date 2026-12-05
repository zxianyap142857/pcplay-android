package io.github.zxianyap142857.pcplay.ui

import android.content.Context
import android.os.SystemClock
import io.github.zxianyap142857.pcplay.audit.AuditLog
import io.github.zxianyap142857.pcplay.audit.AuditType
import io.github.zxianyap142857.pcplay.importer.ImportProgress
import io.github.zxianyap142857.pcplay.util.AppLog
import io.github.zxianyap142857.pcplay.util.UserMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs imports (copying and unpacking games) for the whole app, not for one
 * screen. The work keeps going when the screen rotates, the user switches
 * apps or the phone screen turns off: [ImportService] keeps the app running
 * in the foreground with a progress notification while a job is active.
 */
class ImportRunner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val audit: AuditLog,
) {
    private val _state = MutableStateFlow<ImportState>(ImportState.Idle)
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** One-line messages for the library screen (results and errors). */
    val message = MutableStateFlow<String?>(null)

    private var job: Job? = null
    private var lastReport = 0L

    val isRunning: Boolean get() = job?.isActive == true

    fun setState(state: ImportState) {
        _state.value = state
    }

    /** Progress updates, at most about five per second so the screen stays smooth. */
    fun report(p: ImportProgress) {
        val now = SystemClock.elapsedRealtime()
        val finished = p.totalBytes > 0 && p.doneBytes >= p.totalBytes
        if (!finished && now - lastReport < 200 && _state.value is ImportState.Working) return
        lastReport = now
        _state.value = ImportState.Working(p)
        ImportService.update(context, p)
    }

    fun run(action: String, block: suspend () -> Unit) {
        job?.cancel()
        _state.value = ImportState.Working(ImportProgress("Please wait", 0, 0))
        ImportService.start(context)
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (c: CancellationException) {
                withContext(NonCancellable) {
                    audit.record(AuditType.IMPORT_CANCELLED, detail = action)
                }
                throw c
            } catch (t: Throwable) {
                AppLog.w("$action failed", t)
                _state.value = ImportState.Idle
                message.value = UserMessages.forError(action, t)
                audit.record(AuditType.IMPORT_FAILED, detail = "$action: ${t.javaClass.simpleName}")
            } finally {
                // Only the newest job may end the foreground service.
                if (job === coroutineContext.job || job == null) {
                    if (_state.value is ImportState.Working) _state.value = ImportState.Idle
                    ImportService.stop(context)
                }
            }
        }
        job = next
        next.start()
    }

    fun cancel() {
        job?.cancel()
        _state.value = ImportState.Idle
        ImportService.stop(context)
    }
}
