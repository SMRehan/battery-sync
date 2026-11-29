package com.rehansyed.batterysync.wear

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.SigningCheck
import com.rehansyed.batterysync.shared.UpdateRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.MessageDigest

/**
 * Sideload build: installs a newer watch build that the phone sent over the Data Layer
 * (channel `/bs/update-apk/<code>/<name>`) through Android's own installer, which keeps the app's data.
 * Android accepts only an update signed with this app's key, so a wrong file can never replace the app.
 *
 * The install starts as soon as the file is staged, with USER_ACTION_NOT_REQUIRED (silent once this app
 * is its own installer of record). When Android still wants a confirmation: if the app is open the
 * confirmation opens at once; otherwise a notification ("Tap to install") carries it, because Android
 * blocks activity starts from the background (seen on Pixel Watch 2, Android 17).
 *
 * Wear OS has no "Install unknown apps" screen; grant it once per watch with
 * [UpdateRules.ALLOW_INSTALLS_COMMAND] (it survives updates). The phone's update card shows the command.
 * Pattern from prayer-times-android `WatchInstaller.kt`.
 */
object WatchUpdates {
    const val CHANNEL_PREFIX = "/bs/update-apk/"
    const val SUPPORTED = true
    private const val TAG = "WatchUpdates"
    private const val PREFS = "watch-update"

    /** A newer build that's received and ready to install. */
    data class Staged(val code: Long, val name: String)

    private val stagedState = MutableStateFlow<Staged?>(null)
    val staged: StateFlow<Staged?> = stagedState

    private val mismatchState = MutableStateFlow(false)

    /**
     * True when the phone sent a build signed by someone else than this copy (kept across restarts,
     * forgotten once another build is installed). The file is dropped, never installed: Android would refuse it.
     */
    val signingMismatch: StateFlow<Boolean> = mismatchState

    @Volatile private var startedActivities = 0

    /** True while an activity of this app is on screen: only then may a confirmation screen be opened. */
    val appOpen: Boolean get() = startedActivities > 0

    /** Called once from the Application: tracks whether the app is open. */
    fun init(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities++ }
            override fun onActivityStopped(activity: Activity) { if (startedActivities > 0) startedActivities-- }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** What the watch reports to the phone: whether it may install updates (the phone shows the adb step when not). */
    fun installAllowed(c: Context): Boolean? = allowed(c)

    private fun file(c: Context) = File(c.filesDir, "update.apk")

    /** One partial file per version, so a stale channel for another build never clobbers a transfer in flight. */
    private fun partFile(c: Context, code: Long) = File(c.filesDir, "update-$code.part")

    /** Reads what's staged; drops it once this build is as new (it was installed). */
    fun load(c: Context) {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        mismatchState.value = prefs.getLong("signing_mismatch_for", 0) == WearState.installedVersionCode(c)
        val code = prefs.getLong("code", 0)
        val f = file(c)
        if (code == 0L || !f.exists() || code <= WearState.installedVersionCode(c)) {
            f.delete()
            val mismatchFor = prefs.getLong("signing_mismatch_for", 0)
            prefs.edit().clear().putLong("signing_mismatch_for", mismatchFor).apply()
            stagedState.value = null
            UpdateNotice.clear(c)
        } else {
            stagedState.value = Staged(code, prefs.getString("name", "").orEmpty())
        }
    }

    /**
     * Starts the file transfer for [channel] and returns at once. Play services writes the bytes
     * itself, so this process can be frozen meanwhile without killing the channel. The check and
     * staging happen in [onInputClosed].
     */
    fun receive(c: Context, channel: ChannelClient.Channel) {
        val code = parsePath(channel.path)?.first ?: return
        val part = partFile(c, code)
        part.delete()
        Wearable.getChannelClient(c).receiveFile(channel, Uri.fromFile(part), false)
            .addOnFailureListener { Log.i(TAG, "receiveFile failed: ${it.message}") }
    }

    /** The transfer ended: stage the file if it arrived whole and is a newer build of this app. */
    fun onInputClosed(c: Context, channel: ChannelClient.Channel, closeReason: Int, errorCode: Int) {
        val (code, name) = parsePath(channel.path) ?: return
        val part = partFile(c, code)
        try {
            if (closeReason != ChannelClient.ChannelCallback.CLOSE_REASON_NORMAL) {
                Log.i(TAG, "transfer of $name ($code) failed: reason $closeReason, error $errorCode")
                part.delete()
                return
            }
            @Suppress("DEPRECATION")
            val info = c.packageManager.getPackageArchiveInfo(part.path, PackageManager.GET_SIGNING_CERTIFICATES)
            if (part.length() == 0L || info?.packageName != c.packageName || info.longVersionCode != code ||
                code <= WearState.installedVersionCode(c)
            ) {
                Log.i(TAG, "dropped $name ($code): not a newer build of this app")
                part.delete()
                return
            }
            if (!SigningCheck.sameSigner(signerDigests(installedInfo(c)), signerDigests(info))) {
                Log.i(TAG, "dropped $name ($code): signed by another key than the installed copy")
                part.delete()
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("signing_mismatch_for", WearState.installedVersionCode(c)).apply()
                mismatchState.value = true
                return
            }
            part.renameTo(file(c))
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("code", code).putString("name", name).apply()
            stagedState.value = Staged(code, name)
            Log.i(TAG, "staged $name ($code), ${file(c).length()} bytes")
            // Straight on to installing, so nobody has to open the app. Without the one-time grant the
            // app's card says so (and the phone shows the steps).
            if (allowed(c)) runCatching { install(c, file(c), fromUser = false) }.onFailure { Log.i(TAG, "auto-install failed: ${it.message}") }
            else Log.i(TAG, "staged but installs are not allowed yet (needs the one-time appops grant)")
        } catch (e: Exception) {
            Log.i(TAG, "staging failed: ${e.message}")
            part.delete()
        } finally {
            runCatching { Wearable.getChannelClient(c).close(channel) }
        }
    }

    private fun installedInfo(c: Context): PackageInfo? =
        runCatching { c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()

    /** sha256 hex digests of the certificates [info] was signed with; empty when they can't be read. */
    private fun signerDigests(info: PackageInfo?): List<String> = runCatching {
        val signers = info?.signingInfo?.apkContentsSigners ?: return@runCatching emptyList()
        signers.map { SigningCheck.digestHex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }
    }.getOrDefault(emptyList())

    /** `/bs/update-apk/<code>/<name>` to (code, name), or null when it isn't one. */
    private fun parsePath(path: String): Pair<Long, String>? {
        if (!path.startsWith(CHANNEL_PREFIX)) return null
        val parts = path.removePrefix(CHANNEL_PREFIX).split("/", limit = 2)
        val code = parts.getOrNull(0)?.toLongOrNull() ?: return null
        return code to parts.getOrNull(1).orEmpty()
    }

    /** Whether Android lets this app request installs (the one-time adb appops grant). */
    fun allowed(c: Context): Boolean = c.packageManager.canRequestPackageInstalls()

    /** Installs what's staged; false when nothing is, or installs aren't allowed. Call from a tap in the open app. */
    fun installStaged(c: Context): Boolean {
        val f = file(c)
        if (stagedState.value == null || !f.exists() || !allowed(c)) return false
        install(c, f, fromUser = true)
        return true
    }

    private fun install(c: Context, f: File, fromUser: Boolean) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(f.length())
            // No confirmation once this app is its own installer of record (it installed the build that's there).
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            f.inputStream().use { input ->
                session.openWrite("update.apk", 0, f.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val done = PendingIntent.getBroadcast(
                c, id, Intent(c, InstallResultReceiver::class.java).setPackage(c.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(done.intentSender)
        }
        Log.i(TAG, "install session $id committed (${f.length()} bytes, fromUser=$fromUser)")
    }
}

/**
 * Android's answer to an install. When it wants a confirmation: opened at once if the app is open,
 * otherwise a "Tap to install" notification. On success the notification goes; the new build reports its
 * version on MY_PACKAGE_REPLACED ([UpdateReceiver]).
 */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("WatchUpdates", "install status $status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                when (UpdateRules.routePending(WatchUpdates.appOpen)) {
                    UpdateRules.PendingRoute.START_NOW ->
                        runCatching { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { UpdateNotice.post(c, confirm) }
                    UpdateRules.PendingRoute.NOTIFY -> UpdateNotice.post(c, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> UpdateNotice.clear(c)
        }
    }
}

/** The watch's "battery-sync update ready · Tap to install" notification (needs POST_NOTIFICATIONS, asked at app start). */
internal object UpdateNotice {
    private const val CHANNEL = "updates"
    private const val ID = 4701

    fun post(c: Context, confirm: Intent) {
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val name = WatchUpdates.staged.value?.name.orEmpty()
        val tap = PendingIntent.getActivity(
            c, ID, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = android.app.Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_bs_watch)
            .setContentTitle(if (name.isNotEmpty()) "battery-sync $name ready" else "battery-sync update ready")
            .setContentText("Tap to install")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID, n) }.onFailure { Log.i("WatchUpdates", "notice not posted: ${it.message}") }
    }

    fun clear(c: Context) {
        runCatching { c.getSystemService(android.app.NotificationManager::class.java).cancel(ID) }
    }
}
