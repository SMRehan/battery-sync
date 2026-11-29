package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** One file inside a backup: [path] is relative to the app's data dir (or `watch/<path>` for the watch's own files). */
@Serializable
data class BackupFile(val path: String, val size: Long, val sha256: String)

/** `manifest.json`, the last entry of a backup zip. */
@Serializable
data class BackupManifest(
    val format: Int = BackupLogic.FORMAT,
    val appVersionCode: Int,
    val appVersionName: String,
    /** Room schema version of `databases/battery-sync.db` (0 when the backup holds no database, as on the watch). */
    val dbSchemaVersion: Int,
    val createdMs: Long,
    val watchIncluded: Boolean,
    val files: List<BackupFile>,
)

enum class BackupProblem { NOT_A_BACKUP, BAD_MANIFEST, NEWER_FORMAT, NEWER_SCHEMA, UNSAFE_PATH, MISSING_FILE, EXTRA_FILE, HASH_MISMATCH }

class BackupException(val problem: BackupProblem, message: String) : Exception(message)

/** Pure rules of the backup: which files, which names are safe, whether a manifest can be restored. */
object BackupLogic {
    const val FORMAT = 1
    const val MANIFEST_NAME = "manifest.json"
    const val DB_PATH = "databases/battery-sync.db"
    const val WATCH_PREFIX = "watch/"
    const val SHARED_PREFS_DIR = "shared_prefs/"
    const val DATASTORE_DIR = "files/datastore/" // Android DataStore keeps its files under files/datastore

    /** Dirs backed up whole: every store a feature adds there is included without touching this code. */
    val STORE_DIRS: List<String> = listOf(SHARED_PREFS_DIR, DATASTORE_DIR)

    /** Names that are not user data: transient files and libraries' own bookkeeping. */
    private val SKIP_SUFFIXES = listOf(".tmp", ".bak", ".lock", ".corrupt")
    private val SKIP_PREFIXES = listOf("androidx.work.", "com.google.", "WebView", "Chromium")

    /** From a listing of paths relative to the data dir, the ones a backup holds (sorted). */
    fun select(listing: List<String>, includeDatabase: Boolean = true): List<String> = listing
        .map { it.replace('\\', '/') }
        .filter { p ->
            (includeDatabase && p == DB_PATH) ||
                (STORE_DIRS.any { p.startsWith(it) && p.length > it.length } && !skipped(p.substringAfterLast('/')))
        }
        .distinct().sorted()

    private fun skipped(name: String) = SKIP_SUFFIXES.any { name.endsWith(it) } || SKIP_PREFIXES.any { name.startsWith(it) }

    fun watchEntry(path: String): String = WATCH_PREFIX + path
    fun isWatchEntry(path: String): Boolean = path.startsWith(WATCH_PREFIX)
    fun unwatch(path: String): String = path.removePrefix(WATCH_PREFIX)

    /**
     * Whether restoring [path] may write that file. Blocks `..`, absolute and backslash paths (zip slip),
     * and anything outside the database and the store dirs. Watch entries only carry store files.
     */
    fun isSafeTarget(path: String, allowDatabase: Boolean = true): Boolean {
        if (path.isEmpty() || path.startsWith("/") || path.contains('\\') || path.contains('\u0000')) return false
        val segments = path.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
        val watch = isWatchEntry(path)
        val inner = if (watch) unwatch(path) else path
        if (inner == DB_PATH) return allowDatabase && !watch
        return STORE_DIRS.any { inner.startsWith(it) && inner.length > it.length }
    }

    fun toJson(m: BackupManifest): String = Protocol.json.encodeToString(m)

    fun parseManifest(text: String): BackupManifest {
        val m = try {
            Protocol.json.decodeFromString(BackupManifest.serializer(), text)
        } catch (e: Exception) {
            throw BackupException(BackupProblem.BAD_MANIFEST, "The backup's manifest cannot be read.")
        }
        return m
    }

    /** Throws unless this app can restore [m]: same or older format and database schema. */
    fun checkCompatible(m: BackupManifest, appSchemaVersion: Int) {
        if (m.format > FORMAT) throw BackupException(BackupProblem.NEWER_FORMAT, "This backup was made by a newer version of the app. Update the app and try again.")
        if (m.dbSchemaVersion > appSchemaVersion) {
            throw BackupException(BackupProblem.NEWER_SCHEMA, "This backup was made by a newer version of the app (database version ${m.dbSchemaVersion}, this app has $appSchemaVersion). Update the app and try again.")
        }
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}

/** Zip pack and unpack for backups, streaming (java.util.zip, MessageDigest), no Android types. */
object BackupZip {
    /** A file to put in the zip under [path]; [open] is called once, when it is written. */
    class Source(val path: String, val open: () -> InputStream)

    /** Files unpacked and verified into the staging dir: [files] maps a manifest path to its staged file. */
    class Staged(val manifest: BackupManifest, val files: Map<String, File>)

    /** Writes [sources] and then `manifest.json` (with each file's size and sha256) to [out]; returns the manifest. */
    fun write(
        out: OutputStream, sources: List<Source>, appVersionCode: Int, appVersionName: String,
        dbSchemaVersion: Int, createdMs: Long, watchIncluded: Boolean,
    ): BackupManifest {
        val zip = ZipOutputStream(out)
        val files = ArrayList<BackupFile>(sources.size)
        val buf = ByteArray(32 * 1024)
        for (s in sources) {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            zip.putNextEntry(ZipEntry(s.path).apply { time = createdMs })
            s.open().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                    zip.write(buf, 0, n)
                    size += n
                }
            }
            zip.closeEntry()
            files += BackupFile(s.path, size, BackupLogic.hex(digest.digest()))
        }
        val manifest = BackupManifest(BackupLogic.FORMAT, appVersionCode, appVersionName, dbSchemaVersion, createdMs, watchIncluded, files)
        zip.putNextEntry(ZipEntry(BackupLogic.MANIFEST_NAME).apply { time = createdMs })
        zip.write(BackupLogic.toJson(manifest).toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        zip.finish()
        zip.flush()
        return manifest
    }

    /**
     * Reads a backup from [input] into [staging] (one file per entry, nothing outside it), then checks the
     * manifest, the database schema version against [appSchemaVersion], and every size and sha256.
     * On any failure the staging dir is emptied and a [BackupException] says why.
     */
    fun read(input: InputStream, staging: File, appSchemaVersion: Int, allowDatabase: Boolean = true): Staged {
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            val staged = LinkedHashMap<String, Pair<File, BackupFile>>()
            var manifestText: String? = null
            val zip = ZipInputStream(input)
            val buf = ByteArray(32 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) continue
                val name = entry.name
                if (name == BackupLogic.MANIFEST_NAME) {
                    val bytes = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_MANIFEST_BYTES) throw BackupException(BackupProblem.BAD_MANIFEST, "The backup's manifest is too large.")
                        bytes.write(buf, 0, n)
                    }
                    manifestText = bytes.toString(Charsets.UTF_8.name())
                    continue
                }
                if (!BackupLogic.isSafeTarget(name, allowDatabase)) throw BackupException(BackupProblem.UNSAFE_PATH, "The backup holds a file that is not allowed: $name")
                if (name in staged) throw BackupException(BackupProblem.UNSAFE_PATH, "The backup lists $name twice.")
                val target = File(staging, name)
                target.parentFile?.mkdirs()
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                FileOutputStream(target).use { out ->
                    val din = DigestInputStream(zip, digest)
                    while (true) {
                        val n = din.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        size += n
                    }
                }
                staged[name] = target to BackupFile(name, size, BackupLogic.hex(digest.digest()))
            }
            val text = manifestText ?: throw BackupException(BackupProblem.NOT_A_BACKUP, "This is not a battery sync backup (no manifest).")
            val manifest = BackupLogic.parseManifest(text)
            BackupLogic.checkCompatible(manifest, appSchemaVersion)
            for (f in manifest.files) {
                if (!BackupLogic.isSafeTarget(f.path, allowDatabase)) throw BackupException(BackupProblem.UNSAFE_PATH, "The backup lists a file that is not allowed: ${f.path}")
                val got = staged[f.path]?.second ?: throw BackupException(BackupProblem.MISSING_FILE, "The backup is incomplete: ${f.path} is missing.")
                if (got.size != f.size || !got.sha256.equals(f.sha256, ignoreCase = true)) {
                    throw BackupException(BackupProblem.HASH_MISMATCH, "The backup is damaged: ${f.path} does not match its checksum.")
                }
            }
            val listed = manifest.files.map { it.path }.toSet()
            staged.keys.firstOrNull { it !in listed }?.let { throw BackupException(BackupProblem.EXTRA_FILE, "The backup holds a file its manifest does not list: $it") }
            return Staged(manifest, staged.mapValues { it.value.first })
        } catch (e: Throwable) {
            staging.deleteRecursively()
            if (e is java.util.zip.ZipException || e is java.io.EOFException) {
                throw BackupException(BackupProblem.NOT_A_BACKUP, "This file is not a complete battery sync backup.")
            }
            throw e
        }
    }

    private const val MAX_MANIFEST_BYTES = 1 shl 20
}
