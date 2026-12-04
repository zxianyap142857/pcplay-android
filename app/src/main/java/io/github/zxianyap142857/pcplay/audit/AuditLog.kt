package io.github.zxianyap142857.pcplay.audit

import io.github.zxianyap142857.pcplay.core.TextSanitizer
import io.github.zxianyap142857.pcplay.data.AuditDao
import io.github.zxianyap142857.pcplay.data.AuditEventEntity
import io.github.zxianyap142857.pcplay.data.GameEntity
import java.util.concurrent.TimeUnit

/** What happened. Stored as text, so never rename the values. */
enum class AuditType(val label: String) {
    APP_STARTED("App started"),
    GAME_IMPORTED("Game added"),
    IMPORT_FAILED("Import failed"),
    IMPORT_CANCELLED("Import cancelled"),
    GAME_LAUNCHED("Game launched"),
    LAUNCH_BLOCKED("Launch not possible"),
    GAME_RENAMED("Game renamed"),
    PROFILE_CHANGED("Game settings changed"),
    GAME_REMOVED("Game removed"),
    CRASH_RECORDED("App closed unexpectedly"),
    LOG_CLEARED("Audit log cleared"),
    ;

    companion object {
        fun labelOf(type: String) = entries.firstOrNull { it.name == type }?.label ?: type
    }
}

/**
 * Local audit log of imports, launches and settings changes.
 * It lives in the app's private database and is never uploaded.
 */
class AuditLog(private val dao: AuditDao) {

    suspend fun record(type: AuditType, game: GameEntity? = null, detail: String = "") {
        dao.insert(
            AuditEventEntity(
                at = System.currentTimeMillis(),
                type = type.name,
                gameId = game?.id,
                gameTitle = game?.title?.let { TextSanitizer.clean(it, 120) },
                detail = TextSanitizer.clean(detail, MAX_DETAIL_CHARS),
            ),
        )
        trim()
    }

    fun observe() = dao.observeRecent(SHOW_LIMIT)

    suspend fun clear() {
        dao.clear()
        record(AuditType.LOG_CLEARED)
    }

    private suspend fun trim() {
        dao.deleteOlderThan(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(KEEP_DAYS))
        dao.keepNewest(KEEP_ROWS)
    }

    private companion object {
        const val MAX_DETAIL_CHARS = 300
        const val KEEP_ROWS = 5_000
        const val KEEP_DAYS = 365L
        const val SHOW_LIMIT = 1_000
    }
}
