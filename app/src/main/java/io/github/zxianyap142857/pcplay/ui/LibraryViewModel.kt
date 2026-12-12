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
import io.github.zxianyap142857.pcplay.core.GameRunner
import io.github.zxianyap142857.pcplay.core.ImportLimits
import io.github.zxianyap142857.pcplay.core.MovieQuality
import io.github.zxianyap142857.pcplay.core.PluginFamily
import io.github.zxianyap142857.pcplay.core.TextSanitizer
import io.github.zxianyap142857.pcplay.data.AuditEventEntity
import io.github.zxianyap142857.pcplay.data.GameEntity
import io.github.zxianyap142857.pcplay.data.GameProfile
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

    /** Imports belong to the app, not this screen, so they survive leaving it. */
    private val imports = graph.imports
    val importState: StateFlow<ImportState> = imports.state

    private val _message = imports.message
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _plugins = MutableStateFlow<List<InstalledPlugin>>(emptyList())
    val plugins: StateFlow<List<InstalledPlugin>> = _plugins.asStateFlow()

    private val _defaultMovieQuality = MutableStateFlow(graph.settings.defaultMovieQuality)
    val defaultMovieQuality: StateFlow<MovieQuality> = _defaultMovieQuality.asStateFlow()

    fun dismissMessage() {
        _message.value = null
    }

    fun refreshPlugins() {
        viewModelScope.launch(Dispatchers.IO) {
            _plugins.value = runCatching { graph.plugins.installed() }.getOrDefault(emptyList())
        }
    }

    // ----------------------------------------------------------------- import

    fun onFolderPicked(uri: Uri) = imports.run("Adding the folder") {
        val info = importer.inspectFolder(uri, imports::report)
        imports.setState(ImportState.ChooseMode(info))
    }

    fun confirmFolder(info: FolderInfo, copyToPhone: Boolean) = imports.run("Adding the game") {
        val game = if (copyToPhone) importer.copyToPhone(info, imports::report) else importer.addInPlace(info)
        imports.setState(ImportState.Idle)
        _message.value = "Added “${game.title}” (${Engine.fromId(game.engineId).displayName})."
    }

    fun onArchivePicked(uri: Uri) = imports.run("Unpacking the archive") {
        val game = importer.importArchive(uri, imports::report)
        imports.setState(ImportState.Idle)
        _message.value = "Added “${game.title}” (${Engine.fromId(game.engineId).displayName})."
    }

    fun cancelImport() = imports.cancel()

    // ----------------------------------------------------------------- launch

    suspend fun prepareLaunch(game: GameEntity): LaunchResult = withContext(Dispatchers.IO) {
        val engine = Engine.fromId(game.engineId)
        val chosen = GameProfile.runner(game.profileJson)
        val family = GameRunner.familyFor(engine, chosen)
        val blocked: String? = when (family) {
            PluginFamily.JOIPLAY -> "${engine.displayName} games already run in JoiPlay. " +
                "To run the game's own Windows program instead, use Play with… and pick the Windows add-on."
            PluginFamily.NONE -> "PCPlay could not find a supported engine in this game's files."
            else -> null
        }
        if (blocked != null) return@withContext block(game, blocked)
        val plugin = graph.plugins.findFor(family)
            // No engine add-on installed: the Windows add-on can run the game's own .exe.
            ?: (if (family != PluginFamily.WINDOWS && GameRunner.canChoose(engine)) graph.plugins.findFor(PluginFamily.WINDOWS) else null)
            ?: return@withContext block(game, missingAddOnMessage(engine, family))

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
        // The add-on gets every setting resolved, with the defaults filled in.
        val launchProfile = GameProfile.forLaunch(game.profileJson, graph.settings.defaultMovieQuality)
        LaunchResult.Start(
            graph.plugins.buildLaunchIntent(plugin, game.copy(profileJson = launchProfile), folder),
            graph.plugins.launchOptions(),
            game,
        )
    }

    private fun missingAddOnMessage(engine: Engine, family: PluginFamily): String =
        if (family == PluginFamily.WINDOWS && engine.family != PluginFamily.WINDOWS) {
            "This game is set to play with the Windows add-on. Install it, or choose \u201cPlay with\u201d \u2192 \u201c${GameRunner.NATIVE.label}\u201d in the game's menu."
        } else {
            "Install the ${family.displayName} to play ${engine.displayName} games."
        }

    fun onLaunched(game: GameEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            graph.database.games().update(game.copy(lastPlayedAt = System.currentTimeMillis()))
            val family = GameRunner.familyFor(Engine.fromId(game.engineId), GameProfile.runner(game.profileJson))
            audit.record(AuditType.GAME_LAUNCHED, game, family.displayName)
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

    /** Sets one game's movie quality; null makes it follow the default again. */
    fun setMovieQuality(game: GameEntity, quality: MovieQuality?) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = graph.database.games().get(game.id) ?: return@launch
            if (GameProfile.movieQuality(current.profileJson) == quality) return@launch
            graph.database.games().update(
                current.copy(profileJson = GameProfile.withMovieQuality(current.profileJson, quality)),
            )
            audit.record(AuditType.PROFILE_CHANGED, current, "Movie quality: ${quality?.label ?: "Default"}")
        }
    }

    /** Chooses which add-on runs one game (engine add-on or Windows add-on). */
    fun setRunner(game: GameEntity, runner: GameRunner) {
        viewModelScope.launch(Dispatchers.IO) {
            val current = graph.database.games().get(game.id) ?: return@launch
            if ((GameProfile.runner(current.profileJson) ?: GameRunner.DEFAULT) == runner) return@launch
            graph.database.games().update(
                current.copy(profileJson = GameProfile.withRunner(current.profileJson, runner)),
            )
            audit.record(AuditType.PROFILE_CHANGED, current, "Play with: ${runner.label}")
        }
    }

    /** Sets the movie quality for games that have no choice of their own. */
    fun setDefaultMovieQuality(quality: MovieQuality) {
        if (quality == _defaultMovieQuality.value) return
        graph.settings.defaultMovieQuality = quality
        _defaultMovieQuality.value = quality
        viewModelScope.launch(Dispatchers.IO) {
            audit.record(AuditType.PROFILE_CHANGED, null, "Default movie quality (KiriKiri): ${quality.label}")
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
