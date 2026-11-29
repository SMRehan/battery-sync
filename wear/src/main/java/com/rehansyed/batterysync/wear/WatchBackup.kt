package com.rehansyed.batterysync.wear

import android.content.Context
import android.os.Process
import android.util.Log
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.BackupException
import com.rehansyed.batterysync.shared.BackupLogic
import com.rehansyed.batterysync.shared.BackupZip
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.tasks.await
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The watch's half of the phone's backup: its own SharedPreferences and DataStore files (level history,
 * health, complication state; a few hundred KB at most) as one zip with the same manifest as the phone's.
 */
object WatchBackup {
    private const val TAG = "WatchBackup"
    private const val KEY_LAST_RESTORE = "last_restore_id"
    /** This object's own bookkeeping file: never part of a backup, never deleted by a restore. */
    private const val OWN_PREFS = "shared_prefs/watch-backup.xml"

    private fun listing(root: File): List<String> =
        listOf("shared_prefs", "files/datastore").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        }

    /** The zip of this watch's stores. */
    fun pack(context: Context): ByteArray {
        val root = context.dataDir
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        val out = ByteArrayOutputStream()
        BackupZip.write(
            out, BackupLogic.select(listing(root), includeDatabase = false).filter { it != OWN_PREFS }.map { p -> BackupZip.Source(p) { FileInputStream(File(root, p)) } },
            info.longVersionCode.toInt(), info.versionName ?: "", 0, System.currentTimeMillis(), watchIncluded = true,
        )
        return out.toByteArray()
    }

    /** The phone asked for a backup: reply with a DataItem holding the zip as an asset, tagged with its request id. */
    suspend fun reply(context: Context, requestId: String) {
        val bytes = runCatching { pack(context) }.getOrElse { Log.w(TAG, "pack failed", it); return }
        runCatching {
            val req = PutDataMapRequest.create(Protocol.PATH_WATCH_BACKUP_DATA)
            req.dataMap.putAsset(Protocol.KEY_BACKUP_BLOB, Asset.createFromBytes(bytes))
            req.dataMap.putString(Protocol.KEY_BACKUP_ID, requestId)
            req.dataMap.putLong(Protocol.KEY_BACKUP_TIME, System.currentTimeMillis())
            Wearable.getDataClient(context).putDataItem(req.asPutDataRequest().setUrgent()).await()
        }.onFailure { Log.w(TAG, "backup reply failed: ${it.message}") }
    }

    /**
     * The phone sent a restore: verify it, write the files atomically, ask the system to refresh complications
     * and tiles, and end the process so every store is read fresh from the restored files.
     * A request older than [Protocol.RESTORE_MAX_AGE_MS], or one already applied, is ignored.
     */
    suspend fun restore(context: Context, item: DataItem) {
        val map = DataMapItem.fromDataItem(item).dataMap
        val id = map.getString(Protocol.KEY_BACKUP_ID) ?: return
        val sentMs = map.getLong(Protocol.KEY_BACKUP_TIME)
        val prefs = context.getSharedPreferences("watch-backup", Context.MODE_PRIVATE)
        // Delete the item either way so a reinstalled watch app never receives it later.
        runCatching { Wearable.getDataClient(context).deleteDataItems(item.uri).await() }
        if (id == prefs.getString(KEY_LAST_RESTORE, null)) return
        if (kotlin.math.abs(System.currentTimeMillis() - sentMs) > Protocol.RESTORE_MAX_AGE_MS) { Log.w(TAG, "stale restore ignored"); return }
        val asset = map.getAsset(Protocol.KEY_BACKUP_BLOB) ?: return
        val bytes = Wearable.getDataClient(context).getFdForAsset(asset).await().let { r -> r.inputStream.use { it.readBytes() } }
        val root = context.dataDir
        val staging = File(context.filesDir, "restore-staging")
        val staged = try {
            BackupZip.read(ByteArrayInputStream(bytes), staging, 0, allowDatabase = false)
        } catch (e: BackupException) {
            Log.w(TAG, "restore refused: ${e.message}"); return
        }
        val keep = staged.files.keys
        staged.files.forEach { (path, f) ->
            val dest = File(root, path)
            dest.parentFile?.mkdirs()
            Files.move(f.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        BackupLogic.select(listing(root), includeDatabase = false).filter { it !in keep && it != OWN_PREFS }.forEach { File(root, it).delete() }
        staging.deleteRecursively()
        prefs.edit().putString(KEY_LAST_RESTORE, id).commit()
        WearState.refreshComplications(context)
        Thread.sleep(500)
        Process.killProcess(Process.myPid())
    }
}
