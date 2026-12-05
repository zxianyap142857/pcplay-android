package io.github.zxianyap142857.pcplay.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface GameDao {
    @Query("SELECT * FROM games ORDER BY COALESCE(last_played_at, added_at) DESC")
    fun observeAll(): Flow<List<GameEntity>>

    @Query("SELECT * FROM games WHERE id = :id")
    suspend fun get(id: String): GameEntity?

    @Query("SELECT local_dir FROM games WHERE local_dir IS NOT NULL")
    suspend fun allLocalDirs(): List<String>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(game: GameEntity)

    @Update
    suspend fun update(game: GameEntity)

    @Query("DELETE FROM games WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_events ORDER BY at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<AuditEventEntity>>

    @Insert
    suspend fun insert(event: AuditEventEntity)

    @Query("DELETE FROM audit_events WHERE at < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM audit_events WHERE id NOT IN (SELECT id FROM audit_events ORDER BY at DESC, id DESC LIMIT :keep)")
    suspend fun keepNewest(keep: Int)

    @Query("DELETE FROM audit_events")
    suspend fun clear()
}
