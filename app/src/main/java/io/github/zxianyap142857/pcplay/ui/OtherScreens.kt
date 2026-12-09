package io.github.zxianyap142857.pcplay.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zxianyap142857.pcplay.audit.AuditType
import io.github.zxianyap142857.pcplay.core.PluginFamily
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuditLogScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    val events by vm.auditEvents.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Audit log") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
                actions = { IconButton(onClick = { confirmClear = true }) { Icon(Icons.Filled.Delete, contentDescription = "Clear log") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
        ) {
            item {
                Text(
                    "Imports, launches and changes are recorded here. This log stays on this phone and is never uploaded.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            items(events, key = { it.id }) { e ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(AuditType.labelOf(e.type), style = MaterialTheme.typography.titleSmall)
                    e.gameTitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (e.detail.isNotEmpty()) Text(e.detail, style = MaterialTheme.typography.bodySmall)
                    Text(format.format(Date(e.at)), style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider()
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the audit log?") },
            text = { Text("All entries are deleted. A new entry records that the log was cleared.") },
            confirmButton = { TextButton(onClick = { vm.clearAuditLog(); confirmClear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

private data class AddonInfo(val family: PluginFamily, val engines: String, val phase: String)

private val ADDONS = listOf(
    AddonInfo(PluginFamily.KIRIKIRI, "KiriKiri 2 / Z (.xp3)", "Phase 1"),
    AddonInfo(PluginFamily.YURIS, "YU-RIS (.ypf), for example Liquid games. Standard script key only", "Phase 2"),
    AddonInfo(PluginFamily.WINDOWS, "Siglus, BGI, CatSystem2, Artemis, Unity and other Windows games", "Phase 3"),
    AddonInfo(PluginFamily.GODOT, "Godot (.pck)", "Phase 4"),
    AddonInfo(PluginFamily.NSCRIPTER, "NScripter / ONScripter", "Later"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddonsScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    val installed by vm.plugins.collectAsStateWithLifecycle()
    val defaultMovieQuality by vm.defaultMovieQuality.collectAsStateWithLifecycle()
    var pickingQuality by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshPlugins() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Engine add-ons") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "PCPlay finds a game and hands it to an add-on that runs its engine. Each add-on is a separate app you install only if you need it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(ADDONS) { addon ->
                val match = installed.firstOrNull { it.family == addon.family }
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(addon.family.displayName, style = MaterialTheme.typography.titleMedium)
                        Text(addon.engines, style = MaterialTheme.typography.bodySmall)
                        val status = when {
                            match == null -> "Not installed · planned for ${addon.phase}"
                            !match.usable -> "Installed but not trusted or out of date (${match.label})"
                            else -> "Installed (${match.label})"
                        }
                        Text(status, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                        if (addon.family == PluginFamily.KIRIKIRI) {
                            TextButton(onClick = { pickingQuality = true }, modifier = Modifier.padding(top = 4.dp)) {
                                Text("Default movie quality: ${defaultMovieQuality.label}")
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Ren'Py, RPG Maker, TyranoScript and HTML5 games are left to JoiPlay. PCPlay works fully offline and has no internet permission.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
    if (pickingQuality) {
        MovieQualityDialog(
            title = "Default movie quality",
            selected = defaultMovieQuality,
            defaultQuality = null,
            onPick = { it?.let(vm::setDefaultMovieQuality) },
            onCancel = { pickingQuality = false },
        )
    }
}
