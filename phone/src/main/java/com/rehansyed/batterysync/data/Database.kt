package com.rehansyed.batterysync.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** Where a reading came from, so methods can be compared side by side. */
enum class Source { OWN, SHIZUKU, AUTOMATE, WATCH, BLUETOOTH, MAC, HOME_ASSISTANT }

/**
 * One battery reading for one device. The phone writes one on every level or charge-state
 * change and at most once a minute otherwise; other devices write when they report.
 */
@Entity(tableName = "reading", indices = [Index("deviceId", "timestampMs")])
data class ReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val timestampMs: Long,
    val level: Int,
    val chargeState: String,
    val currentMa: Int? = null,
    val chargeCounterUah: Long? = null,
    val voltageMv: Int? = null,
    val temperatureC: Float? = null,
    val screenOn: Boolean? = null,
    val source: String = Source.OWN.name,
    /** Earbuds only (schema 3): per-part levels and charging flags of a Fast Pair reading; null = not reported. */
    val leftLevel: Int? = null,
    val rightLevel: Int? = null,
    val caseLevel: Int? = null,
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
)

/** A device we know about, with its latest state (JSON-encoded BatteryState) and user settings. */
@Entity(tableName = "device")
data class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val lastStateJson: String,
    val lastSeenMs: Long,
    val ratedHours: Double? = null,
    val designCapacityMah: Double? = null,
    val hidden: Boolean = false,
    /** Per-device switches on the device screen. */
    val showOnWidgets: Boolean = true,
    val alertEnabled: Boolean = true,
    /** Low-level alert for this device; null = the global default. */
    val alertLevel: Int? = null,
)

/** A finished charging session as measured by one method. */
@Entity(tableName = "charge_session", indices = [Index("deviceId", "endMs")])
data class ChargeSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val method: String,
    val startMs: Long,
    val endMs: Long,
    val startLevel: Int,
    val endLevel: Int,
    val chargedMah: Double,
    val deepSleepFraction: Double,
)

/**
 * One prediction the app made, kept until the event it predicted has happened, so it can be
 * scored ("off by 14 min on average, 12 days"). [kind] is a PredictionKind name from shared.
 */
@Entity(tableName = "prediction", indices = [Index("deviceId", "kind", "madeAtMs")])
data class PredictionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceId: String,
    val kind: String,
    val madeAtMs: Long,
    /** When the app said the event would happen. */
    val predictedAtMs: Long,
    /** Level the prediction was about (e.g. 30), or null for non-level predictions. */
    val targetLevel: Int? = null,
    /** When it actually happened; null until resolved. */
    val actualAtMs: Long? = null,
    /** Signed error in minutes (actual - predicted); null until resolved. */
    val errorMin: Int? = null,
    /** OPEN, RESOLVED or EXPIRED (the event never happened, e.g. plugged in first). */
    val status: String = "OPEN",
)

/** An alert or tip that was shown, kept for the Alerts screen. [type] is free text key (low, alarm, heat, drain, silent, tip). */
@Entity(tableName = "alert", indices = [Index("timeMs")])
data class AlertEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timeMs: Long,
    val type: String,
    val title: String,
    val text: String,
    val deviceId: String? = null,
)

@Dao
interface BatteryDao {
    @Insert
    suspend fun insertReading(reading: ReadingEntity)

    /** Several rows in one transaction (Room runs a list insert as one): the watch's offline backlog. */
    @Insert
    suspend fun insertReadings(readings: List<ReadingEntity>)

    /** Timestamps of a device's stored rows from [fromMs] to [toMs] inclusive, to dedupe a backfill. */
    @Query("SELECT timestampMs FROM reading WHERE deviceId = :deviceId AND timestampMs BETWEEN :fromMs AND :toMs")
    suspend fun readingTimesBetween(deviceId: String, fromMs: Long, toMs: Long): List<Long>

    /** Timestamps of a device's rows NOT from [excludeSource], from [fromMs] to [toMs]: where the device itself has readings (Home Assistant gap fill). */
    @Query("SELECT timestampMs FROM reading WHERE deviceId = :deviceId AND source != :excludeSource AND timestampMs BETWEEN :fromMs AND :toMs")
    suspend fun readingTimesExcludingSource(deviceId: String, excludeSource: String, fromMs: Long, toMs: Long): List<Long>

    @Query("SELECT * FROM reading WHERE deviceId = :deviceId AND timestampMs >= :sinceMs ORDER BY timestampMs")
    suspend fun readingsSince(deviceId: String, sinceMs: Long): List<ReadingEntity>

    /** A device's rows from [fromMs] to [toMs] inclusive, oldest first (the Mac history dedupe). */
    @Query("SELECT * FROM reading WHERE deviceId = :deviceId AND timestampMs BETWEEN :fromMs AND :toMs ORDER BY timestampMs")
    suspend fun readingsBetween(deviceId: String, fromMs: Long, toMs: Long): List<ReadingEntity>

    @Query("SELECT * FROM reading WHERE deviceId = :deviceId AND timestampMs >= :sinceMs ORDER BY timestampMs")
    fun observeReadingsSince(deviceId: String, sinceMs: Long): Flow<List<ReadingEntity>>

    /** The newest row of a device that carries a part level (earbuds history dedupe). */
    @Query("SELECT * FROM reading WHERE deviceId = :deviceId AND (leftLevel IS NOT NULL OR rightLevel IS NOT NULL OR caseLevel IS NOT NULL) ORDER BY timestampMs DESC LIMIT 1")
    suspend fun lastPartsReading(deviceId: String): ReadingEntity?

    @Query("DELETE FROM reading WHERE timestampMs < :beforeMs")
    suspend fun pruneReadings(beforeMs: Long)

    // Home Assistant source (ha/HaSync.kt): newest row for the store rule, and removal when a sensor is unticked.
    @Query("SELECT * FROM reading WHERE deviceId = :deviceId ORDER BY timestampMs DESC LIMIT 1")
    suspend fun lastReading(deviceId: String): ReadingEntity?

    @Query("DELETE FROM reading WHERE deviceId = :deviceId AND source = :source")
    suspend fun deleteReadingsFrom(deviceId: String, source: String)

    @Query("DELETE FROM device WHERE id = :id")
    suspend fun deleteDevice(id: String)

    @Upsert
    suspend fun upsertDevice(device: DeviceEntity)

    @Query("SELECT * FROM device WHERE id = :id")
    suspend fun device(id: String): DeviceEntity?

    @Query("SELECT * FROM device WHERE hidden = 0")
    fun observeDevices(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM device WHERE hidden = 0")
    suspend fun devices(): List<DeviceEntity>

    // Per-device settings (data/DeviceSettings.kt): targeted updates so a concurrent reading never undoes them.
    @Query("SELECT * FROM device WHERE id = :id")
    fun observeDevice(id: String): Flow<DeviceEntity?>

    @Query("UPDATE device SET ratedHours = :hours WHERE id = :id")
    suspend fun setRatedHours(id: String, hours: Double?)

    @Query("UPDATE device SET designCapacityMah = :mah WHERE id = :id")
    suspend fun setDesignCapacity(id: String, mah: Double?)

    @Query("UPDATE device SET alertEnabled = :enabled WHERE id = :id")
    suspend fun setAlertEnabled(id: String, enabled: Boolean)

    @Query("UPDATE device SET alertLevel = :level WHERE id = :id")
    suspend fun setAlertLevel(id: String, level: Int?)

    @Query("UPDATE device SET showOnWidgets = :show WHERE id = :id")
    suspend fun setShowOnWidgets(id: String, show: Boolean)

    @Query("UPDATE device SET hidden = :hidden WHERE id = :id")
    suspend fun setHidden(id: String, hidden: Boolean)

    @Insert
    suspend fun insertPrediction(p: PredictionEntity): Long

    @Update
    suspend fun updatePrediction(p: PredictionEntity)

    @Query("SELECT * FROM prediction WHERE status = 'OPEN' ORDER BY madeAtMs")
    suspend fun openPredictions(): List<PredictionEntity>

    @Query("SELECT * FROM prediction WHERE deviceId = :deviceId AND kind = :kind ORDER BY madeAtMs DESC LIMIT :limit")
    suspend fun predictions(deviceId: String, kind: String, limit: Int = 200): List<PredictionEntity>

    @Query("SELECT * FROM prediction ORDER BY madeAtMs DESC LIMIT :limit")
    fun observePredictions(limit: Int = 500): Flow<List<PredictionEntity>>

    @Insert
    suspend fun insertAlert(a: AlertEntity): Long

    @Query("SELECT * FROM alert ORDER BY timeMs DESC LIMIT :limit")
    fun observeAlerts(limit: Int = 100): Flow<List<AlertEntity>>

    @Query("SELECT * FROM alert WHERE type = :type ORDER BY timeMs DESC LIMIT 1")
    suspend fun lastAlertOfType(type: String): AlertEntity?

    @Query("SELECT * FROM charge_session WHERE deviceId = :deviceId AND endMs >= :sinceMs ORDER BY endMs DESC")
    fun observeSessionsSince(deviceId: String, sinceMs: Long): Flow<List<ChargeSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChargeSessionEntity)

    @Query("SELECT * FROM charge_session WHERE deviceId = :deviceId ORDER BY endMs DESC LIMIT :limit")
    suspend fun sessions(deviceId: String, limit: Int = 50): List<ChargeSessionEntity>

    // Data, units and charts: export and "Delete all data" (no schema change).
    @Query("SELECT * FROM reading WHERE id > :afterId ORDER BY id LIMIT :limit")
    suspend fun readingsAfter(afterId: Long, limit: Int): List<ReadingEntity>

    @Query("SELECT * FROM charge_session ORDER BY startMs")
    suspend fun allSessions(): List<ChargeSessionEntity>

    @Query("DELETE FROM reading")
    suspend fun deleteAllReadings()

    @Query("DELETE FROM charge_session")
    suspend fun deleteAllSessions()

    @Query("DELETE FROM prediction")
    suspend fun deleteAllPredictions()

    @Query("DELETE FROM alert")
    suspend fun deleteAllAlerts()

    /** Per-device settings back to their defaults; the last known state stays. */
    @Query("UPDATE device SET ratedHours = NULL, designCapacityMah = NULL, hidden = 0, showOnWidgets = 1, alertEnabled = 1, alertLevel = NULL")
    suspend fun resetDeviceSettings()

    @Query("SELECT * FROM charge_session WHERE deviceId = :deviceId ORDER BY endMs DESC LIMIT :limit")
    fun observeSessions(deviceId: String, limit: Int = 50): Flow<List<ChargeSessionEntity>>
}

@Database(entities = [ReadingEntity::class, DeviceEntity::class, ChargeSessionEntity::class, PredictionEntity::class, AlertEntity::class], version = BatteryDatabase.SCHEMA_VERSION, exportSchema = true)
abstract class BatteryDatabase : RoomDatabase() {
    abstract fun dao(): BatteryDao

    companion object {
        /** The Room schema version: backups record it, and the schema guard test checks it against phone/schemas. */
        const val SCHEMA_VERSION = 3

        @Volatile private var instance: BatteryDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE device ADD COLUMN showOnWidgets INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE device ADD COLUMN alertEnabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE device ADD COLUMN alertLevel INTEGER")
                db.execSQL("CREATE TABLE IF NOT EXISTS prediction (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, deviceId TEXT NOT NULL, kind TEXT NOT NULL, madeAtMs INTEGER NOT NULL, predictedAtMs INTEGER NOT NULL, targetLevel INTEGER, actualAtMs INTEGER, errorMin INTEGER, status TEXT NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_prediction_deviceId_kind_madeAtMs ON prediction (deviceId, kind, madeAtMs)")
                db.execSQL("CREATE TABLE IF NOT EXISTS alert (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timeMs INTEGER NOT NULL, type TEXT NOT NULL, title TEXT NOT NULL, text TEXT NOT NULL, deviceId TEXT)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_alert_timeMs ON alert (timeMs)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reading ADD COLUMN leftLevel INTEGER")
                db.execSQL("ALTER TABLE reading ADD COLUMN rightLevel INTEGER")
                db.execSQL("ALTER TABLE reading ADD COLUMN caseLevel INTEGER")
                db.execSQL("ALTER TABLE reading ADD COLUMN leftCharging INTEGER")
                db.execSQL("ALTER TABLE reading ADD COLUMN rightCharging INTEGER")
                db.execSQL("ALTER TABLE reading ADD COLUMN caseCharging INTEGER")
            }
        }

        /** Every upgrade step, one per version: the schema guard test requires N → N+1 for each N below [SCHEMA_VERSION]. Never destructive. */
        val MIGRATIONS: List<Migration> = listOf(MIGRATION_1_2, MIGRATION_2_3)

        /** Restore: closes the database and forgets it so the next [get] opens whatever file is on disk. */
        fun closeForRestore() = synchronized(this) {
            instance?.close()
            instance = null
        }

        fun get(context: Context): BatteryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, BatteryDatabase::class.java, "battery-sync.db")
                .addMigrations(*MIGRATIONS.toTypedArray())
                .build().also { instance = it }
        }
    }
}
