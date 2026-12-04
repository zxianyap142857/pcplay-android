package io.github.zxianyap142857.pcplay.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** Local-only database: the game library and the audit log. */
@Database(entities = [GameEntity::class, AuditEventEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun games(): GameDao
    abstract fun audit(): AuditDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "pcplay.db").build()
    }
}
