package io.github.zxianyap142857.pcplay.plugins

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import io.github.zxianyap142857.pcplay.BuildConfig
import io.github.zxianyap142857.pcplay.core.Engine
import io.github.zxianyap142857.pcplay.core.PluginContract
import io.github.zxianyap142857.pcplay.core.PluginFamily
import io.github.zxianyap142857.pcplay.data.GameEntity

/** An engine add-on found on the phone. */
data class InstalledPlugin(
    val packageName: String,
    val activityName: String,
    val family: PluginFamily,
    val contractVersion: Int,
    val label: String,
    /** True when the add-on is signed with the same key as the launcher. */
    val sameSigner: Boolean,
) {
    val usable: Boolean get() = contractVersion == PluginContract.CONTRACT_VERSION && (sameSigner || BuildConfig.DEBUG)
}

/**
 * Finds engine add-ons (separate plugin APKs) and builds the intent that
 * hands a game folder to one of them. The launcher itself never runs game code.
 */
class PluginRegistry(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    fun installed(): List<InstalledPlugin> {
        val intent = Intent(PluginContract.ACTION_RUN_GAME)
        val infos: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.GET_META_DATA)
        }
        return infos.mapNotNull { ri ->
            val ai = ri.activityInfo ?: return@mapNotNull null
            val meta = ai.metaData ?: return@mapNotNull null
            val family = PluginFamily.fromId(meta.getString(PluginContract.META_PLUGIN_FAMILY) ?: "") ?: return@mapNotNull null
            if (family == PluginFamily.JOIPLAY || family == PluginFamily.NONE) return@mapNotNull null
            val version = meta.getInt(PluginContract.META_CONTRACT_VERSION, 0)
            InstalledPlugin(
                packageName = ai.packageName,
                activityName = ai.name,
                family = family,
                contractVersion = version,
                label = ri.loadLabel(pm).toString().take(80),
                sameSigner = pm.checkSignatures(context.packageName, ai.packageName) == PackageManager.SIGNATURE_MATCH,
            )
        }
    }

    fun findFor(family: PluginFamily): InstalledPlugin? = installed().firstOrNull { it.family == family && it.usable }

    /**
     * Start options for an add-on. On Android 14+ PCPlay shares its identity,
     * so the add-on can check that PCPlay (and not another app) started it.
     */
    fun launchOptions(): Bundle? =
        if (Build.VERSION.SDK_INT >= 34) {
            ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
        } else {
            null
        }

    /** Builds the launch intent and grants the add-on access to the game folder only. */
    fun buildLaunchIntent(plugin: InstalledPlugin, game: GameEntity, folderUri: Uri): Intent =
        Intent(PluginContract.ACTION_RUN_GAME).apply {
            component = ComponentName(plugin.packageName, plugin.activityName)
            setDataAndType(folderUri, "vnd.android.document/directory")
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_DOCUMENT,
            )
            putExtra(PluginContract.EXTRA_CONTRACT_VERSION, PluginContract.CONTRACT_VERSION)
            putExtra(PluginContract.EXTRA_GAME_ID, game.id)
            putExtra(PluginContract.EXTRA_GAME_TITLE, game.title)
            putExtra(PluginContract.EXTRA_ENGINE_ID, Engine.fromId(game.engineId).id)
            putExtra(PluginContract.EXTRA_PROFILE_JSON, game.profileJson)
        }
}
