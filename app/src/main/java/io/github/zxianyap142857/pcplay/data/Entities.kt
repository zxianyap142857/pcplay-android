package io.github.zxianyap142857.pcplay.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** Where a game's files live. Stored as text, so never rename the values. */
enum class StorageMode {
    /** Played from where the user keeps it (internal storage folder or USB drive), through Android's picker. */
    IN_PLACE,

    /** Copied or extracted into PCPlay's private storage on the phone. */
    INTERNAL,
}

@Entity(tableName = "games")
data class GameEntity(
    @PrimaryKey val id: String,
    val title: String,
    @ColumnInfo(name = "engine_id") val engineId: String,
    @ColumnInfo(name = "detect_reason") val detectReason: String,
    val storage: String,
    /** Android tree URI of the folder, for [StorageMode.IN_PLACE]. */
    @ColumnInfo(name = "tree_uri") val treeUri: String?,
    /** Folder name under PCPlay's private games folder, for [StorageMode.INTERNAL]. */
    @ColumnInfo(name = "local_dir") val localDir: String?,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "file_count") val fileCount: Int,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "last_played_at") val lastPlayedAt: Long?,
    /** Per-game settings handed to the add-on (resolution, text speed, Wine options ...). */
    @ColumnInfo(name = "profile_json") val profileJson: String = "{}",
)

val GameEntity.storageMode: StorageMode
    get() = runCatching { StorageMode.valueOf(storage) }.getOrDefault(StorageMode.INTERNAL)

/** One line of the local audit log. Stays on the phone; never uploaded. */
@Entity(tableName = "audit_events", indices = [Index("at")])
data class AuditEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val type: String,
    @ColumnInfo(name = "game_id") val gameId: String?,
    @ColumnInfo(name = "game_title") val gameTitle: String?,
    val detail: String,
)
