package io.github.zxianyap142857.pcplay.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.zxianyap142857.pcplay.BuildConfig
import io.github.zxianyap142857.pcplay.util.CrashRecorder

enum class Screen { LIBRARY, AUDIT_LOG, ADDONS }

@Composable
fun PcPlayRoot(vm: LibraryViewModel = viewModel()) {
    var screen by rememberSaveable { mutableStateOf(Screen.LIBRARY) }
    BackHandler(enabled = screen != Screen.LIBRARY) { screen = Screen.LIBRARY }

    when (screen) {
        Screen.LIBRARY -> LibraryScreen(vm, onOpen = { screen = it })
        Screen.AUDIT_LOG -> AuditLogScreen(vm, onBack = { screen = Screen.LIBRARY })
        Screen.ADDONS -> AddonsScreen(vm, onBack = { screen = Screen.LIBRARY })
    }

    CrashNotice()
}

/** After a crash, tell the user once. Release builds never show the stack trace. */
@Composable
private fun CrashNotice() {
    val context = LocalContext.current
    var show by remember { mutableStateOf(CrashRecorder.hasCrash(context)) }
    if (!show) return
    val details = if (BuildConfig.DEBUG) CrashRecorder.details(context)?.take(3_000) else null
    AlertDialog(
        onDismissRequest = { },
        title = { Text("PCPlay closed unexpectedly") },
        text = {
            Text(
                "Sorry about that. The details were saved on this phone only and were not sent anywhere." +
                    (details?.let { "\n\n[debug]\n$it" } ?: ""),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                CrashRecorder.clear(context)
                show = false
            }) { Text("OK") }
        },
    )
}
