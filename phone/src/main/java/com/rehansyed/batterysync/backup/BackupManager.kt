package com.rehansyed.batterysync.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.BuildConfig
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.shared.BackupException
import com.rehansyed.batterysync.shared.BackupLogic
import com.rehansyed.batterysync.shared.BackupZip
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.sync.WatchLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Back up and restore everything the app keeps: the Room database, every SharedPreferences and DataStore
 * file, and (when the watch is reachable) the watch's own stores. One zip, written through the storage
 * picker: no storage permission, no network. The pure rules live in shared/BackupManifest.kt.
 */
object BackupManager {
    private const val TAG = "BackupManager"
    private const val WATCH_WAIT_MS = 20_000L
    private const val PENDING_WATCH = "pending-watch-restore.zip"
    private const val STAGING = "restore-staging"

    class BackupResult(val ok: Boolean, val text: String)

    /** A backup unpacked and verified, waiting for the user's yes. */
    class Inspected(val staged: BackupZip.Staged) {
        val createdMs: Long get() = staged.manifest.createdMs
        val hasWatch: Boolean get() = staged.files.keys.any(BackupLogic::isWatchEntry)
    }

    // Watch backup replies, keyed by request id (PhoneListenerService hands them over).
    private val waiting = HashMap<String, CompletableDeferred<ByteArray>>()

    /** Called by PhoneListenerService when the watch's [Protocol.PATH_WATCH_BACKUP_DATA] item arrives. */
    fun onWatchBlob(id: String, bytes: ByteArray) {
        synchronized(waiting) { waiting.remove(id) }?.complete(bytes)
    }

    // ---- backup ----

    suspend fun backup(context: Context, uri: Uri): BackupResult = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val root = app.dataDir
        val tmp = File(app.cacheDir, "backup-tmp").apply { deleteRecursively(); mkdirs() }
        var finished = false
        try {
            // The watch first: it can take seconds, and the database snapshot below blocks writers.
            val fetched = fetchWatch(app, tmp)
            val watch = fetched.staged
            val db = BatteryDatabase.get(app).openHelper.writableDatabase
            checkpoint(db)
            val sources = ArrayList<BackupZip.Source>()
            BackupLogic.select(listing(root)).forEach { p -> sources += BackupZip.Source(p) { FileInputStream(File(root, p)) } }
            watch?.files?.toSortedMap()?.forEach { (p, f) -> sources += BackupZip.Source(BackupLogic.watchEntry(p)) { FileInputStream(f) } }
            val out = app.contentResolver.openOutputStream(uri, "w") ?: return@withContext BackupResult(false, "Could not save the file")
            // A read snapshot keeps the WAL from being copied back into the database file while we copy it.
            db.beginTransactionNonExclusive()
            try {
                db.query("SELECT count(*) FROM sqlite_master").use { it.moveToFirst() }
                out.buffered().use { o ->
                    BackupZip.write(o, sources, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, BatteryDatabase.SCHEMA_VERSION, System.currentTimeMillis(), watch != null)
                }
            } finally {
                db.endTransaction()
            }
            finished = true
            BackupResult(true, if (watch != null) "Backup saved: phone and watch data" else "Backup saved: phone data only. ${fetched.note}")
        } catch (e: Exception) {
            Log.w(TAG, "backup failed", e)
            BackupResult(false, "Backup failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            tmp.deleteRecursively()
            if (!finished) runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) }
        }
    }

    private class WatchFetch(val staged: BackupZip.Staged?, val note: String = "")

    private fun checkpoint(db: SupportSQLiteDatabase) {
        repeat(5) { attempt ->
            val busy = db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            if (busy == 0) return
            Thread.sleep(200L * (attempt + 1))
        }
        throw IllegalStateException("the database is busy, try again in a moment")
    }

    private fun listing(root: File): List<String> =
        listOf("databases", "shared_prefs", "files/datastore").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        }

    /** Asks the reachable watch for its backup; staged is null (with a note saying why) when it cannot be had. */
    private suspend fun fetchWatch(app: Context, tmp: File): WatchFetch {
        val nodes = WatchLink.reachableNodes(app)
        if (nodes.isEmpty()) return WatchFetch(null, "The watch was not reachable, so its data is not in this backup.")
        val id = UUID.randomUUID().toString()
        val reply = CompletableDeferred<ByteArray>()
        synchronized(waiting) { waiting[id] = reply }
        try {
            nodes.forEach { node ->
                runCatching { Wearable.getMessageClient(app).sendMessage(node.id, Protocol.PATH_WATCH_BACKUP, id.encodeToByteArray()).await() }
            }
            val bytes = withTimeoutOrNull(WATCH_WAIT_MS) { reply.await() }
            if (bytes == null) return WatchFetch(null, "The watch did not answer in time, so its data is not in this backup.")
            return try {
                WatchFetch(BackupZip.read(ByteArrayInputStream(bytes), File(tmp, "watch"), 0, allowDatabase = false))
            } catch (e: BackupException) {
                WatchFetch(null, "The watch's data could not be read (${e.message}), so it is not in this backup.")
            }
        } finally {
            synchronized(waiting) { waiting.remove(id) }
        }
    }

    // ---- restore ----

    /** Reads and verifies the zip at [uri] into a staging dir. Throws [BackupException] with a clear message. */
    suspend fun inspect(context: Context, uri: Uri): Inspected = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val input = app.contentResolver.openInputStream(uri) ?: throw BackupException(com.rehansyed.batterysync.shared.BackupProblem.NOT_A_BACKUP, "Could not open the file.")
        input.buffered().use { Inspected(BackupZip.read(it, File(app.filesDir, STAGING), BatteryDatabase.SCHEMA_VERSION)) }
    }

    fun discard(context: Context) {
        File(context.applicationContext.filesDir, STAGING).deleteRecursively()
    }

    /**
     * Replaces this phone's data with [inspected], sends the watch part (or keeps it for later), and restarts
     * the app process. Returns only if something failed before the point of no return.
     */
    suspend fun apply(context: Context, inspected: Inspected): String? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val root = app.dataDir
        val phoneFiles = inspected.staged.files.filterKeys { !BackupLogic.isWatchEntry(it) }
        val watchFiles = inspected.staged.files.filterKeys(BackupLogic::isWatchEntry).mapKeys { BackupLogic.unwatch(it.key) }
        try {
            // The watch blob first, while everything still runs; if it cannot be sent it waits on disk.
            val watchBlob = if (watchFiles.isEmpty()) null else packWatch(watchFiles, inspected.staged.manifest.createdMs)
            // Stop writers: the service, then the database.
            app.stopService(android.content.Intent(app, MonitorService::class.java))
            repeat(20) { if (MonitorService.instance != null) delay(100) }
            BatteryDatabase.closeForRestore()
            val dbDir = File(root, "databases")
            listOf("-wal", "-shm", "-journal").forEach { File(dbDir, "battery-sync.db$it").delete() }
            // Atomic per file: the staged file is renamed over the live one.
            phoneFiles.forEach { (path, staged) -> replace(staged, File(root, path)) }
            // What the backup does not hold goes, so the phone matches the backup.
            BackupLogic.select(listing(root), includeDatabase = false).filter { it !in phoneFiles }.forEach { File(root, it).delete() }
            discard(app)
            if (watchBlob != null) {
                if (!sendWatchRestore(app, watchBlob)) File(app.filesDir, PENDING_WATCH).writeBytes(watchBlob)
            }
        } catch (e: Exception) {
            Log.w(TAG, "restore failed", e)
            return@withContext "Restore failed: ${e.message ?: e.javaClass.simpleName}. Restart the app."
        }
        null
    }

    private fun replace(from: File, to: File) {
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            val part = File(to.parentFile, to.name + ".restoring")
            from.copyTo(part, overwrite = true)
            Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun packWatch(files: Map<String, File>, createdMs: Long): ByteArray {
        val out = ByteArrayOutputStream()
        BackupZip.write(out, files.toSortedMap().map { (p, f) -> BackupZip.Source(p) { FileInputStream(f) } },
            BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, 0, createdMs, watchIncluded = true)
        return out.toByteArray()
    }

    // ---- watch restore ----

    private suspend fun sendWatchRestore(app: Context, blob: ByteArray): Boolean {
        if (!WatchLink.isReachable(app)) return false
        return runCatching {
            val req = PutDataMapRequest.create(Protocol.PATH_WATCH_RESTORE)
            req.dataMap.putAsset(Protocol.KEY_BACKUP_BLOB, Asset.createFromBytes(blob))
            req.dataMap.putLong(Protocol.KEY_BACKUP_TIME, System.currentTimeMillis())
            req.dataMap.putString(Protocol.KEY_BACKUP_ID, UUID.randomUUID().toString())
            Wearable.getDataClient(app).putDataItem(req.asPutDataRequest().setUrgent()).await()
            true
        }.getOrElse { Log.w(TAG, "watch restore send failed: ${it.message}"); false }
    }

    fun hasPendingWatch(context: Context): Boolean = File(context.applicationContext.filesDir, PENDING_WATCH).isFile

    /** Sends the kept watch blob now; true when it was handed to the watch (the file is then removed). */
    suspend fun sendPendingWatch(context: Context): Boolean = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val f = File(app.filesDir, PENDING_WATCH)
        if (!f.isFile) return@withContext false
        val ok = sendWatchRestore(app, f.readBytes())
        if (ok) f.delete()
        ok
    }

    /** Reads the zip asset of a watch DataItem (used by the listener service). */
    suspend fun readAsset(context: Context, item: com.google.android.gms.wearable.DataItem): Pair<String, ByteArray>? {
        val map = DataMapItem.fromDataItem(item).dataMap
        val id = map.getString(Protocol.KEY_BACKUP_ID) ?: return null
        val asset = map.getAsset(Protocol.KEY_BACKUP_BLOB) ?: return null
        val bytes = Wearable.getDataClient(context).getFdForAsset(asset).await().let { r -> r.inputStream.use { it.readBytes() } }
        return id to bytes
    }
}
