package com.rehansyed.batterysync.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.ParcelFileDescriptor
import android.util.Log
import com.rehansyed.batterysync.shared.AutoBackupLogic
import java.io.File

/** Where the agent keeps what the Settings line shows: in the no-backup folder, so it is never restored onto another phone. */
object AutoBackupState {
    private const val FILE = "auto-backup.state"

    fun read(context: Context): AutoBackupLogic.State =
        AutoBackupLogic.State.decode(runCatching { File(context.applicationContext.noBackupFilesDir, FILE).readText() }.getOrNull())

    fun update(context: Context, change: (AutoBackupLogic.State) -> AutoBackupLogic.State) {
        runCatching { File(context.applicationContext.noBackupFilesDir, FILE).writeText(change(read(context)).encode()) }
    }
}

/**
 * Google Drive backup (Android Auto Backup), full-backup only. The files come from `data_extraction_rules.xml` / `backup_rules.xml`.
 * The agent adds three things the rules cannot: it folds the database's WAL into the main file and holds a read snapshot while
 * the files are copied, it leaves the database out of a cloud backup that would break the 25 MB quota ([AutoBackupLogic]), and it
 * records the run for the Settings line.
 */
class AutoBackupAgent : BackupAgent() {
    // Full-backup only (android:fullBackupOnly): the key/value callbacks are never used.
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

    override fun onFullBackup(data: FullBackupDataOutput) {
        val dbFile = getDatabasePath(DB_NAME)
        val deviceTransfer = data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0
        // The Mac pairing keys are in this backup, so it leaves only end-to-end encrypted (or phone to phone). The rules say the same.
        if (!deviceTransfer && data.transportFlags and FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED == 0) {
            AutoBackupState.update(this) { it.copy(needsLock = true) }
            return
        }
        var db: SQLiteDatabase? = null
        try {
            db = if (dbFile.isFile) runCatching { SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE) }.getOrNull() else null
            if (db != null) {
                // The database is in WAL mode: say so, or this connection tries to switch it back to a rollback journal.
                runCatching { db.enableWriteAheadLogging() }
                runCatching { db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() } }
                // A read inside a transaction keeps the WAL from being folded back while the file is copied.
                runCatching { db.beginTransactionNonExclusive(); db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() } }
            }
            val bytes = if (dbFile.isFile) dbFile.length() else 0L
            val include = AutoBackupLogic.includeDatabase(bytes, deviceTransfer)
            if (include) super.onFullBackup(data) else backupWithoutDatabase(data)
            AutoBackupState.update(this) { it.copy(lastRunMs = System.currentTimeMillis(), dbBytes = bytes, dbSkipped = !include, quotaExceeded = false, needsLock = false) }
        } finally {
            runCatching { if (db?.inTransaction() == true) db.endTransaction() }
            runCatching { db?.close() }
        }
    }

    /** The cloud copy without the database: the small stores only, under the same rules (prefs minus the excluded ones, DataStore). */
    private fun backupWithoutDatabase(data: FullBackupDataOutput) {
        // onFullBackup already refused an unencrypted cloud copy.
        val root = dataDir
        val skip = AutoBackupLogic.PHONE_EXCLUDED_PREFS.map { "$it.xml" }.toSet()
        File(root, "shared_prefs").listFiles().orEmpty().filter { it.isFile && it.name !in skip }.forEach { fullBackupFile(it, data) }
        File(root, "files/datastore").walkTopDown().filter { it.isFile }.forEach { fullBackupFile(it, data) }
    }

    override fun onQuotaExceeded(backupDataBytes: Long, quotaBytes: Long) {
        Log.w(TAG, "Auto Backup quota exceeded: $backupDataBytes of $quotaBytes bytes")
        AutoBackupState.update(this) { it.copy(quotaExceeded = true) }
    }

    override fun onRestoreFinished() {
        AutoBackupState.update(this) { it.copy(restoredMs = System.currentTimeMillis()) }
    }

    private companion object {
        const val TAG = "AutoBackupAgent"
        const val DB_NAME = "battery-sync.db"
    }
}
