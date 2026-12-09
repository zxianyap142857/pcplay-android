package io.github.zxianyap142857.pcplay.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.zxianyap142857.pcplay.core.Engine
import io.github.zxianyap142857.pcplay.core.GameRunner
import io.github.zxianyap142857.pcplay.core.ImportLimits
import io.github.zxianyap142857.pcplay.core.PluginFamily
import io.github.zxianyap142857.pcplay.data.GameEntity
import io.github.zxianyap142857.pcplay.data.GameProfile
import io.github.zxianyap142857.pcplay.data.StorageMode
import io.github.zxianyap142857.pcplay.data.storageMode
import io.github.zxianyap142857.pcplay.importer.FolderInfo
import io.github.zxianyap142857.pcplay.importer.ImportProgress
import kotlinx.coroutines.launch

private val ARCHIVE_MIME_TYPES = arrayOf(
    "application/zip",
    "application/x-zip-compressed",
    "application/x-7z-compressed",
    "application/octet-stream",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (Screen) -> Unit) {
    val games by vm.games.collectAsStateWithLifecycle()
    val importState by vm.importState.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val defaultMovieQuality by vm.defaultMovieQuality.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.onFolderPicked(uri)
    }
    val pickArchive = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.onArchivePicked(uri)
    }

    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.dismissMessage()
    }

    var addMenu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<GameEntity?>(null) }
    var removing by remember { mutableStateOf<GameEntity?>(null) }
    var movieSettings by remember { mutableStateOf<GameEntity?>(null) }
    var runnerSettings by remember { mutableStateOf<GameEntity?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PCPlay") },
                actions = {
                    IconButton(onClick = { onOpen(Screen.ADDONS) }) { Icon(Icons.Filled.Build, contentDescription = "Engine add-ons") }
                    IconButton(onClick = { onOpen(Screen.AUDIT_LOG) }) { Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Audit log") }
                },
            )
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(
                    onClick = { addMenu = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Add game") },
                )
                DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Game folder (phone or USB drive)") },
                        onClick = { addMenu = false; pickFolder.launch(null) },
                    )
                    DropdownMenuItem(
                        text = { Text(".zip or .7z archive") },
                        onClick = { addMenu = false; pickArchive.launch(ARCHIVE_MIME_TYPES) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (games.isEmpty()) {
            EmptyLibrary(Modifier.padding(padding))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(games, key = { it.id }) { game ->
                    GameCard(
                        game = game,
                        onPlay = {
                            scope.launch {
                                when (val r = vm.prepareLaunch(game)) {
                                    is LaunchResult.Blocked -> vm.showMessage(r.message)
                                    is LaunchResult.Start -> try {
                                        context.startActivity(r.intent, r.options)
                                        vm.onLaunched(r.game)
                                    } catch (e: ActivityNotFoundException) {
                                        vm.onLaunchFailed(game, e)
                                    } catch (e: SecurityException) {
                                        vm.onLaunchFailed(game, e)
                                    }
                                }
                            }
                        },
                        onRename = { renaming = game },
                        onRemove = { removing = game },
                        onMovieQuality = { movieSettings = game },
                        onRunner = { runnerSettings = game },
                    )
                }
            }
        }
    }

    when (val s = importState) {
        is ImportState.Working -> ProgressDialog(s.progress, onCancel = vm::cancelImport)
        is ImportState.ChooseMode -> ChooseModeDialog(
            info = s.info,
            onInPlace = { vm.confirmFolder(s.info, copyToPhone = false) },
            onCopy = { vm.confirmFolder(s.info, copyToPhone = true) },
            onCancel = vm::cancelImport,
        )
        ImportState.Idle -> Unit
    }

    renaming?.let { game ->
        RenameDialog(game, onDone = { title -> vm.rename(game, title); renaming = null }, onCancel = { renaming = null })
    }
    movieSettings?.let { game ->
        // Read the newest copy, so the dialog shows a choice made a moment ago.
        val current = games.firstOrNull { it.id == game.id } ?: game
        MovieQualityDialog(
            title = "Movie quality",
            selected = GameProfile.movieQuality(current.profileJson),
            defaultQuality = defaultMovieQuality,
            onPick = { vm.setMovieQuality(current, it) },
            onCancel = { movieSettings = null },
        )
    }
    runnerSettings?.let { game ->
        val current = games.firstOrNull { it.id == game.id } ?: game
        RunnerDialog(
            selected = GameProfile.runner(current.profileJson) ?: GameRunner.DEFAULT,
            onPick = { vm.setRunner(current, it); runnerSettings = null },
            onCancel = { runnerSettings = null },
        )
    }
    removing?.let { game ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove “${game.title}”?") },
            text = {
                Text(
                    if (game.storageMode == StorageMode.INTERNAL) {
                        "The copy on this phone and its files will be deleted."
                    } else {
                        "It is removed from the library. The original folder and its files are not touched."
                    },
                )
            },
            confirmButton = { TextButton(onClick = { vm.remove(game); removing = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EmptyLibrary(modifier: Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No games yet", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "Tap “Add game” to pick a game folder from the phone or a USB-C drive, or a .zip / .7z archive.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun GameCard(
    game: GameEntity,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    onMovieQuality: () -> Unit,
    onRunner: () -> Unit,
) {
    val engine = Engine.fromId(game.engineId)
    val family = GameRunner.familyFor(engine, GameProfile.runner(game.profileJson))
    var menu by remember { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onPlay)) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(game.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(onClick = onPlay, label = { Text(engine.displayName) })
                    AssistChip(
                        onClick = onPlay,
                        label = { Text(if (game.storageMode == StorageMode.IN_PLACE) "In place" else "On phone") },
                    )
                }
                val note = when (engine.family) {
                    PluginFamily.JOIPLAY -> "Runs in JoiPlay"
                    PluginFamily.NONE -> "Engine not recognised"
                    else -> family.displayName
                }
                Text("$note · ${formatSize(game.sizeBytes)}", style = MaterialTheme.typography.bodySmall)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    if (GameRunner.canChoose(engine)) {
                        DropdownMenuItem(text = { Text("Play with…") }, onClick = { menu = false; onRunner() })
                    }
                    if (family == PluginFamily.KIRIKIRI) {
                        DropdownMenuItem(text = { Text("Movie quality") }, onClick = { menu = false; onMovieQuality() })
                    }
                    DropdownMenuItem(text = { Text("Remove") }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

@Composable
private fun ProgressDialog(progress: ImportProgress, onCancel: () -> Unit) {
    // Keep the screen on while copying, so the phone does not pause PCPlay.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val fraction = progress.fraction
    AlertDialog(
        onDismissRequest = { },
        title = { Text("Working…") },
        text = {
            Column {
                Text(progress.label)
                Spacer(Modifier.height(12.dp))
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${formatSize(progress.doneBytes)} of ${formatSize(progress.totalBytes)} · ${(fraction * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Big games take a few minutes. You can switch apps; PCPlay keeps copying and shows progress in the notification.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun ChooseModeDialog(info: FolderInfo, onInPlace: () -> Unit, onCopy: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(info.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Text("Engine: ${info.engine.displayName} (${info.reason})")
                Text("${info.fileCount} files · ${formatSize(info.totalBytes)}")
                if (info.engine.family == PluginFamily.JOIPLAY) {
                    Spacer(Modifier.height(8.dp))
                    Text("This engine already runs in JoiPlay. You can still add it to keep your library in one place.")
                }
                Spacer(Modifier.height(12.dp))
                Text("Play in place keeps the files where they are and uses no extra space. Copy to phone keeps working after a USB drive is unplugged, but uses another ${formatSize(info.totalBytes)}.")
                Spacer(Modifier.height(8.dp))
                Text("If the game is already on this phone, choose Play in place, or delete the original folder after copying.")
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onInPlace) { Text("Play in place") }
                Spacer(Modifier.width(4.dp))
                TextButton(onClick = onCopy) { Text("Copy to phone") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun RenameDialog(game: GameEntity, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(game.title) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Rename") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(ImportLimits.MAX_TITLE_CHARS) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        },
        confirmButton = { TextButton(onClick = { onDone(text) }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

internal fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024) String.format(java.util.Locale.US, "%.1f GB", mb / 1024) else String.format(java.util.Locale.US, "%.0f MB", mb)
}
