package com.recordingaudio.saz.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.recordingaudio.saz.model.LogEntity
import com.recordingaudio.saz.model.RecordingEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Query("SELECT * FROM recordings WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): RecordingEntity?

    @Query("SELECT * FROM recordings WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): RecordingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: RecordingEntity): Long

    @Update
    suspend fun update(entity: RecordingEntity)

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Transaction
    suspend fun upsertByUri(entity: RecordingEntity): Long {
        val existing = getByUri(entity.uriString)
        return if (existing != null) {
            update(entity.copy(id = existing.id))
            existing.id
        } else {
            insert(entity)
        }
    }
}

@Dao
interface LogDao {
    @Query("SELECT * FROM diagnostic_logs ORDER BY timestampMs DESC LIMIT 2000")
    fun observeLatest(): Flow<List<LogEntity>>

    @Query("SELECT * FROM diagnostic_logs ORDER BY timestampMs ASC")
    suspend fun getAllOrdered(): List<LogEntity>

    @Insert
    suspend fun insert(entry: LogEntity)

    @Query("DELETE FROM diagnostic_logs WHERE id NOT IN (SELECT id FROM diagnostic_logs ORDER BY timestampMs DESC LIMIT :keepCount)")
    suspend fun trimTo(keepCount: Int)

    @Query("DELETE FROM diagnostic_logs")
    suspend fun clearAll()
}

@Database(
    entities = [RecordingEntity::class, LogEntity::class],
    version = 3,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao
    abstract fun logDao(): LogDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DELETE FROM recordings WHERE id NOT IN (SELECT MIN(id) FROM recordings GROUP BY uriString)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_recordings_uriString ON recordings(uriString)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_recordings_createdAtMs ON recordings(createdAtMs)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_diagnostic_logs_timestampMs ON diagnostic_logs(timestampMs)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE diagnostic_logs ADD COLUMN uid INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diagnostic_logs ADD COLUMN pid INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE diagnostic_logs ADD COLUMN tid INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pulsecap_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
