package io.github.zxianyap142857.pcplay.ui

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.zxianyap142857.pcplay.PcPlayApplication
import io.github.zxianyap142857.pcplay.audit.AuditType
import io.github.zxianyap142857.pcplay.core.Engine
import io.github.zxianyap142857.pcplay.core.ImportLimits
import io.github.zxianyap142857.pcplay.core.PluginFamily
import io.github.zxianyap142857.pcplay.core.TextSanitizer
import io.github.zxianyap142857.pcplay.data.AuditEventEntity
import io.github.zxianyap142857.pcplay.data.GameEntity
import io.github.zxianyap142857.pcplay.data.StorageMode
import io.github.zxianyap142857.pcplay.data.storageMode
import io.github.zxianyap142857.pcplay.importer.FolderInfo
import io.github.zxianyap142857.pcplay.importer.ImportProgress
import io.github.zxianyap142857.pcplay.importer.SafTree
import io.github.zxianyap142857.pcplay.plugins.GamesDocumentsProvider
import io.github.zxianyap142857.pcplay.plugins.InstalledPlugin
import io.github.zxianyap142857.pcplay.util.AppLog
import io.github.zxianyap142857.pcplay.util.UserMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ImportState {
    data object Idle : ImportState
    data class Working(val progress: ImportProgress) : ImportState
    data class ChooseMode(val info: FolderInfo) : ImportState
}

sealed interface LaunchResult {
    data class Start(val intent: Intent, val options: Bundle?, val game: GameEntity) : LaunchResult
    data class Blocked(val message: String) : LaunchResult
}

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = (app as PcPlayApplication).graph
    private val importer = graph.importer
    private val audit = graph.audit

    val games: StateFlow<List<GameEntity>> = graph.database.games().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val auditEvents: StateFlow<List<AuditEventEntity>> = audit.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    private var importJob: Job? = null

    fun dismissMessage() {
        _message.value = null
    }

    fun refreshPlugins() {
        viewModelScope.launch(Dispatchers.IO) {
            _plugins.value = runCatching { graph.plugins.installed() }.getOrDefault(emptyList())
        }
    }

    // ----------------------------------------------------------------- import

    fun onFolderPicked(uri: Uri) = runImport("Adding the folder") {
        val info = importer.inspectFolder(uri, ::report)
        _importState.value = ImportState.ChooseMode(info)
    }

    fun confirmFolder(info: FolderInfo, copyToPhone: Boolean) = runImport("Adding the game") {
        val game = if (copyToPhone) importer.copyToPhone(info, ::report) else importer.addInPlace(info)
        _importState.value = ImportState.Idle
        _message.value = "Added “${game.title}” (${Engine.fromId(game.engineId).displayName})."
    }

    fun onArchivePicked(uri: Uri) = runImport("Unpacking the archive") {
        val game = importer.importArchive(uri, ::report)
        _importState.value = ImportState.Idle
        _message.value = "Added “${game.title}” (${Engine.fromId(game.engineId).displayName})."
    }

    fun cancelImport() {
        importJob?.cancel()
        _importState.value = ImportState.Idle
    }

    private fun report(p: ImportProgress) {
        _importState.value = ImportState.Working(p)
    }

    private fun runImport(action: String, block: suspend () -> Unit) {
        importJob?.cancel()
        _importState.value = ImportState.Working(ImportProgress("Please wait", 0, 0))
        importJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                block()
            } catch (c: CancellationException) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    audit.record(AuditType.IMPORT_CANCELLED, detail = action)
                }
                throw c
            } catch (t: Throwable) {
                AppLog.w("$action failed", t)
                _importState.value = ImportState.Idle
                _message.value = UserMessages.forError(action, t)
                audit.record(AuditType.IMPORT_FAILED, detail = "$action: ${t.javaClass.simpleName}")
            }
        }
    }

    // ----------------------------------------------------------------- launch

    suspend fun prepareLaunch(game: GameEntity): LaunchResult = withContext(Dispatchers.IO) {
        val engine = Engine.fromId(game.engineId)
        val blocked: String? = when (engine.family) {
            PluginFamily.JOIPLAY -> "${engine.displayName} games already run in JoiPlay, so PCPlay does not launch them."
            PluginFamily.NONE -> "PCPlay could not find a supported engine in this game's files."
            else -> null
        }
        if (blocked != null) return@withContext block(game, blocked)

        val plugin = graph.plugins.findFor(engine.family)
            ?: return@withContext block(game, "Install the ${engine.family.displayName} to play ${engine.displayName} games. Add-ons arrive in the next phases.")

        val folder: Uri = when (game.storageMode) {
            StorageMode.IN_PLACE -> {
                val uri = Uri.parse(game.treeUri ?: "")
                if (!SafTree(getApplication<Application>().contentResolver, uri).exists()) {
                    return@withContext block(game, "The game folder is not reachable. If it is on a USB drive, connect it and try again.")
                }
                uri
            }
            StorageMode.INTERNAL -> {
                val dir = graph.importer.localDirOf(game)
                if (dir == null || !dir.isDirectory) {
                    return@withContext block(game, "This game's files are missing from the phone. Remove it and add it again.")
                }
                GamesDocumentsProvider.treeUriFor(dir.name)
            }
        }
        LaunchResult.Start(graph.plugins.buildLaunchIntent(plugin, game, folder), graph.plugins.launchOptions(), game)
    }

    fun onLaunched(game: GameEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            graph.database.games().update(game.copy(lastPlayedAt = System.currentTimeMillis()))
            audit.record(AuditType.GAME_LAUNCHED, game, Engine.fromId(game.engineId).family.displayName)
        }
    }

    fun onLaunchFailed(game: GameEntity, error: Throwable) {
        _message.value = UserMessages.forError("Starting the game", error)
        viewModelScope.launch(Dispatchers.IO) {
            audit.record(AuditType.LAUNCH_BLOCKED, game, "Add-on could not start: ${error.javaClass.simpleName}")
        }
    }

    fun showMessage(text: String) {
        _message.value = text
    }

    private suspend fun block(game: GameEntity, message: String): LaunchResult {
        audit.record(AuditType.LAUNCH_BLOCKED, game, message)
        return LaunchResult.Blocked(message)
    }

    // ------------------------------------------------------------ edit/remove

    fun rename(game: GameEntity, newTitle: String) {
        val clean = TextSanitizer.clean(newTitle, ImportLimits.MAX_TITLE_CHARS)
        if (clean.isEmpty() || clean == game.title) return
        viewModelScope.launch(Dispatchers.IO) {
            graph.database.games().update(game.copy(title = clean))
            audit.record(AuditType.GAME_RENAMED, game, "New title: $clean")
        }
    }

    fun remove(game: GameEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                importer.remove(game)
            } catch (t: Throwable) {
                _message.value = UserMessages.forError("Removing the game", t)
            }
        }
    }

    fun clearAuditLog() {
        viewModelScope.launch(Dispatchers.IO) { audit.clear() }
    }
}
