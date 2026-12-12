package com.bai.studio.data.database

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.bai.studio.data.db.Converters
import com.bai.studio.data.db.DeviceDao
import com.bai.studio.data.db.DeviceNote
import com.bai.studio.data.db.DeviceSighting
import com.bai.studio.data.db.NoteDao
import com.bai.studio.data.db.SightingDao
import com.bai.studio.data.db.TrackedDevice
import kotlinx.coroutines.flow.Flow

@Database(
    entities = [
        AuditEntryEntity::class,
        ChatMessageEntity::class,
        TrackedDevice::class,
        DeviceSighting::class,
        DeviceNote::class
    ],
    version = 3,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class BaiStudioDatabase : RoomDatabase() {
    abstract fun auditDao(): AuditDao
    abstract fun chatDao(): ChatDao
    abstract fun deviceDao(): DeviceDao
    abstract fun sightingDao(): SightingDao
    abstract fun noteDao(): NoteDao

    companion object {
        @Volatile
        private var INSTANCE: BaiStudioDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat_messages ADD COLUMN imageAttachmentsJson TEXT")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Add missing indices on existing tables
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_entries_sessionId ON audit_entries(sessionId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_entries_timestamp ON audit_entries(timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_audit_entries_actionType ON audit_entries(actionType)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_chat_messages_sessionId_timestamp ON chat_messages(sessionId, timestamp)")

                // Create merged device tracking tables
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS tracked_devices (
                        id TEXT NOT NULL PRIMARY KEY,
                        identifier TEXT NOT NULL,
                        name TEXT,
                        type TEXT NOT NULL,
                        subType TEXT,
                        manufacturer TEXT,
                        model TEXT,
                        category TEXT NOT NULL,
                        threat TEXT NOT NULL,
                        alias TEXT,
                        isFavorite INTEGER NOT NULL,
                        isHidden INTEGER NOT NULL,
                        tags TEXT NOT NULL,
                        firstSeen INTEGER NOT NULL,
                        lastSeen INTEGER NOT NULL,
                        sightingCount INTEGER NOT NULL,
                        metadata TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_tracked_devices_identifier ON tracked_devices(identifier)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_devices_lastSeen ON tracked_devices(lastSeen)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_devices_type ON tracked_devices(type)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_devices_isHidden ON tracked_devices(isHidden)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_tracked_devices_isFavorite ON tracked_devices(isFavorite)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS device_sightings (
                        id TEXT NOT NULL PRIMARY KEY,
                        deviceId TEXT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        rssi INTEGER,
                        frequency INTEGER,
                        channel INTEGER,
                        latitude REAL,
                        longitude REAL,
                        accuracy REAL,
                        rawData TEXT,
                        FOREIGN KEY(deviceId) REFERENCES tracked_devices(id) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_device_sightings_deviceId ON device_sightings(deviceId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_device_sightings_deviceId_timestamp ON device_sightings(deviceId, timestamp)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_device_sightings_timestamp ON device_sightings(timestamp)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS device_notes (
                        id TEXT NOT NULL PRIMARY KEY,
                        deviceId TEXT NOT NULL,
                        timestamp INTEGER NOT NULL,
                        content TEXT NOT NULL,
                        isAiGenerated INTEGER NOT NULL,
                        FOREIGN KEY(deviceId) REFERENCES tracked_devices(id) ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_device_notes_deviceId ON device_notes(deviceId)")
            }
        }

        fun getDatabase(context: Context): BaiStudioDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    BaiStudioDatabase::class.java,
                    "bai_studio.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

@Entity(
    tableName = "audit_entries",
    indices = [
        Index(value = ["sessionId"]),
        Index(value = ["timestamp"]),
        Index(value = ["actionType"])
    ]
)
data class AuditEntryEntity(
    @PrimaryKey
    val id: String,
    val timestamp: Long,
    val actionType: String,
    val commandJson: String?,
    val resultJson: String?,
    val riskLevel: String?,
    val userApproved: Boolean?,
    val approvalMethod: String?,
    val sessionId: String,
    val metadataJson: String
)

@Dao
interface AuditDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AuditEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<AuditEntryEntity>)

    @Query("SELECT * FROM audit_entries WHERE sessionId = :sessionId ORDER BY timestamp DESC")
    fun getEntriesForSession(sessionId: String): Flow<List<AuditEntryEntity>>

    @Query("SELECT * FROM audit_entries WHERE sessionId = :sessionId ORDER BY timestamp DESC")
    suspend fun getEntriesForSessionSync(sessionId: String): List<AuditEntryEntity>

    @Query("SELECT * FROM audit_entries ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentEntries(limit: Int): Flow<List<AuditEntryEntity>>

    @Query("SELECT * FROM audit_entries ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentEntriesSync(limit: Int): List<AuditEntryEntity>

    @Query("SELECT * FROM audit_entries WHERE actionType = :actionType ORDER BY timestamp DESC LIMIT :limit")
    fun getEntriesByType(actionType: String, limit: Int): Flow<List<AuditEntryEntity>>

    @Query("DELETE FROM audit_entries WHERE timestamp < :timestamp")
    suspend fun deleteOlderThan(timestamp: Long)

    @Query("DELETE FROM audit_entries")
    suspend fun deleteAll()
}

@Entity(
    tableName = "chat_messages",
    indices = [
        Index(value = ["sessionId", "timestamp"])
    ]
)
data class ChatMessageEntity(
    @PrimaryKey
    val id: String,
    val role: String,
    val content: String,
    val timestamp: Long,
    val toolCallsJson: String?,
    val toolResultsJson: String?,
    val status: String,
    val metadataJson: String?,
    val sessionId: String,
    val imageAttachmentsJson: String? = null
)

@Dao
interface ChatDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: ChatMessageEntity)

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun getMessagesForSession(sessionId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesForSessionSync(sessionId: String): List<ChatMessageEntity>

    @Query("""
        SELECT sessionId, MIN(timestamp) AS firstTimestamp, MAX(timestamp) AS lastTimestamp,
               COUNT(*) AS messageCount
        FROM chat_messages
        GROUP BY sessionId
        ORDER BY lastTimestamp DESC
    """)
    fun getAllSessions(): Flow<List<ChatSessionSummary>>

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAll()
}

data class ChatSessionSummary(
    val sessionId: String,
    val firstTimestamp: Long,
    val lastTimestamp: Long,
    val messageCount: Int
)
