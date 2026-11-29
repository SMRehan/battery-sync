package com.rehansyed.batterysync.privileged

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

/**
 * Optional privileged source through Shizuku: runs the same collector script as the Automate
 * flow (assets/collect.sh) in Shizuku's shell, which also performs the one-time
 * `pm grant BATTERY_STATS / DUMP` to this app, then feeds the JSON into the same pipeline
 * ([PrivilegedPayload]). Nothing leaves the phone; the play flavour has no network anyway.
 */
class ShizukuSource private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("shizuku", Context.MODE_PRIVATE)

    enum class Status { NOT_INSTALLED, NOT_RUNNING, NEEDS_PERMISSION, READY }

    val lastRunMs: Long get() = prefs.getLong(KEY_LAST_RUN, 0)
    val lastError: String? get() = prefs.getString(KEY_ERROR, null)
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(v) = prefs.edit().putBoolean(KEY_ENABLED, v).apply()

    fun status(): Status = when {
        !isInstalled() -> Status.NOT_INSTALLED
        !runCatching { Shizuku.pingBinder() }.getOrDefault(false) -> Status.NOT_RUNNING
        runCatching { Shizuku.checkSelfPermission() }.getOrDefault(PackageManager.PERMISSION_DENIED) != PackageManager.PERMISSION_GRANTED -> Status.NEEDS_PERMISSION
        else -> Status.READY
    }

    private fun isInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0); true
    }.getOrDefault(false)

    /** Shows Shizuku's own permission prompt (it is Shizuku's dialog, not ours). */
    fun requestPermission() {
        runCatching { if (!Shizuku.isPreV11()) Shizuku.requestPermission(REQUEST_CODE) }
    }

    /** Runs the collector once. Returns true when a payload was stored. */
    suspend fun runOnce(): Boolean = withContext(Dispatchers.IO) {
        if (status() != Status.READY) return@withContext false
        runCatching {
            val script = context.assets.open("collect.sh").bufferedReader().readText()
            val out = withTimeout(30_000) { execScript(script, context.packageName) }
            val payload = out.lineSequence().lastOrNull { it.trim().startsWith("{") }
                ?: error("collector printed no JSON")
            val now = System.currentTimeMillis()
            // Same store as Automate: heartbeat bookkeeping and the latest payload.
            PrivilegedStore(context).recordValid(now, INTERVAL_S, privileged = true, payload = payload, error = null)
            PrivilegedPayload.apply(context, payload, com.rehansyed.batterysync.data.Source.SHIZUKU)
            prefs.edit().putLong(KEY_LAST_RUN, now).remove(KEY_ERROR).apply()
            true
        }.getOrElse {
            Log.w(TAG, "collector failed: ${it.message}")
            prefs.edit().putString(KEY_ERROR, it.message?.take(200)).apply()
            false
        }
    }

    /** Pipes the script to `sh -s <pkg>` in Shizuku's shell and returns stdout. */
    private fun execScript(script: String, pkg: String): String {
        // Shizuku 13 hides newProcess; it is still the shortest path to a shell and is what
        // Shizuku's own sample apps use.
        val m = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java)
        m.isAccessible = true
        val process = m.invoke(null, arrayOf("sh", "-s", pkg), null, null) as Process
        process.outputStream.use { it.write(script.toByteArray()) }
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        return text
    }

    private var loop: Job? = null

    /** Runs every 15 minutes while the app process lives, once Shizuku is ready and enabled. */
    fun startPeriodic() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (isActive) {
                if (enabled && status() == Status.READY) runOnce()
                delay(INTERVAL_S * 1000L)
            }
        }
    }

    companion object {
        private const val TAG = "ShizukuSource"
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 7001
        private const val INTERVAL_S = 900
        private const val KEY_LAST_RUN = "last_run_ms"
        private const val KEY_ERROR = "error"
        private const val KEY_ENABLED = "enabled"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile private var instance: ShizukuSource? = null
        fun get(context: Context): ShizukuSource = instance ?: synchronized(this) {
            instance ?: ShizukuSource(context.applicationContext).also { instance = it }
        }
    }
}
