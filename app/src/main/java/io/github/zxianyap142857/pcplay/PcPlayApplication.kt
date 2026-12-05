package io.github.zxianyap142857.pcplay

import android.app.Application
import io.github.zxianyap142857.pcplay.audit.AuditType
import io.github.zxianyap142857.pcplay.util.CrashRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PcPlayApplication : Application() {
    lateinit var graph: AppGraph
        private set

    /** Lives as long as the app process; used for short background writes. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CrashRecorder.install(this)
        graph = AppGraph(this, appScope)
        val crashed = CrashRecorder.hasCrash(this)
        appScope.launch {
            if (crashed) graph.audit.record(AuditType.CRASH_RECORDED, detail = "Details kept on this phone only")
            graph.audit.record(AuditType.APP_STARTED, detail = "Version ${BuildConfig.VERSION_NAME}")
            // Remove half-finished copies left behind when an earlier import was interrupted.
            if (!graph.imports.isRunning) graph.importer.cleanUpInterrupted()
        }
    }
}
