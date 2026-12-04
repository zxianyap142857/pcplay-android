package io.github.zxianyap142857.pcplay

import android.content.Context
import io.github.zxianyap142857.pcplay.audit.AuditLog
import io.github.zxianyap142857.pcplay.data.AppDatabase
import io.github.zxianyap142857.pcplay.importer.GameImporter
import io.github.zxianyap142857.pcplay.plugins.PluginRegistry

/** Simple hand-made dependency container: one of each, created at app start. */
class AppGraph(context: Context) {
    val database = AppDatabase.create(context)
    val audit = AuditLog(database.audit())
    val importer = GameImporter(context.applicationContext, database.games(), audit)
    val plugins = PluginRegistry(context.applicationContext)
}
