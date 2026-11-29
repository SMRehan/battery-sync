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
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.SigningCheck
import com.rehansyed.batterysync.shared.UpdateRules
import com.rehansyed.batterysync.shared.UpdateStatusMessage
import com.rehansyed.batterysync.shared.WatchUpdateAccept
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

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
    const val CHANNEL_PREFIX = WatchUpdateAccept.CHANNEL_PREFIX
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

    /** Channels already being verified (key to epoch ms), so the two triggers in [receive] and [onInputClosed] never both run. */
    private val claimed = ConcurrentHashMap<String, Long>()

    private fun key(channel: ChannelClient.Channel) = "${channel.nodeId}${channel.path}"

    private fun claim(channel: ChannelClient.Channel): Boolean {
        val now = System.currentTimeMillis()
        val prev = claimed.put(key(channel), now)
        return prev == null || now - prev > 120_000
    }

    /**
     * Starts the file transfer for [channel] and returns at once. Play services writes the bytes
     * itself, so this process can be frozen meanwhile without killing the channel.
     *
     * Channel contract (Play services docs): receiveFile "is equivalent to calling getInputStream, reading from
     * the input stream and writing it to a file", written "in a background process owned by Google Play
     * services", so the file can still be growing when onInputClosed arrives. The check therefore waits until the
     * file has the length the phone announced in the channel path ([WatchUpdateAccept]) before it reads it.
     * Verification runs from [onInputClosed], or, when the phone announced a length, also when the receiveFile
     * Task completes (whichever comes first; [claim] lets one through).
     */
    fun receive(c: Context, channel: ChannelClient.Channel) {
        val p = WatchUpdateAccept.parsePath(channel.path) ?: return
        val part = partFile(c, p.code)
        part.delete()
        claimed.remove(key(channel))
        Log.i(TAG, "receiving ${p.name} (${p.code}), announced ${p.length} bytes, sha ${p.sha256?.take(12)}")
        Wearable.getChannelClient(c).receiveFile(channel, Uri.fromFile(part), false)
            .addOnSuccessListener {
                Log.i(TAG, "receiveFile task completed for ${p.code}: ${part.length()} bytes on disk now")
                if (p.length != null) Thread { verifyAndStage(c, channel, p, "receiveFile task") }.start()
            }
            .addOnFailureListener { Log.i(TAG, "receiveFile failed: ${it.message}") }
    }

    /** The transfer ended: verify and stage the file if it arrived whole and is a newer build of this app. */
    fun onInputClosed(c: Context, channel: ChannelClient.Channel, closeReason: Int, errorCode: Int) {
        val p = WatchUpdateAccept.parsePath(channel.path) ?: return
        if (closeReason != ChannelClient.ChannelCallback.CLOSE_REASON_NORMAL) {
            Log.i(TAG, "transfer of ${p.name} (${p.code}) broke: close reason $closeReason, error $errorCode")
            if (!claimed.containsKey(key(channel))) partFile(c, p.code).delete()
            runCatching { Wearable.getChannelClient(c).close(channel) }
            return
        }
        verifyAndStage(c, channel, p, "input closed")
    }

    /** Waits (off the main thread) until the file has stopped growing or has the announced length. */
    private fun waitForFile(part: File, announced: Long?) {
        val start = System.currentTimeMillis()
        var last = -1L
        var lastChange = start
        while (true) {
            val now = System.currentTimeMillis()
            val len = part.length()
            if (announced != null && len >= announced) return
            if (len != last) { last = len; lastChange = now }
            val stable = now - lastChange
            if (announced == null && len > 0 && stable >= 1_500) return
            if (stable >= 20_000 || now - start >= 600_000) return
            Thread.sleep(250)
        }
    }

    private fun sha256Hex(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return SigningCheck.digestHex(md.digest())
    }

    private fun verifyAndStage(c: Context, channel: ChannelClient.Channel, p: WatchUpdateAccept.Path, trigger: String) {
        if (!claim(channel)) return
        val part = partFile(c, p.code)
        val name = p.name
        try {
            waitForFile(part, p.length)
            val len = part.length()
            Log.i(TAG, "checking $name (${p.code}) after $trigger: $len bytes on disk, announced ${p.length}")
            val actualSha = if (p.sha256 != null && len > 0 && (p.length == null || len == p.length)) sha256Hex(part) else null
            @Suppress("DEPRECATION")
            val info = if (len > 0) c.packageManager.getPackageArchiveInfo(part.path, PackageManager.GET_SIGNING_CERTIFICATES) else null
            if (len > 0 && info == null) {
                val head = runCatching { part.inputStream().use { i -> ByteArray(4).also { i.read(it) }.joinToString("") { "%02x".format(it) } } }.getOrNull()
                Log.i(TAG, "getPackageArchiveInfo returned null for $name ($len bytes, first bytes $head)")
            }
            val verdict = WatchUpdateAccept.decide(
                WatchUpdateAccept.Input(
                    fileLength = len, announcedLength = p.length, announcedSha256 = p.sha256, actualSha256 = actualSha,
                    parsed = info?.let { WatchUpdateAccept.Parsed(it.packageName, it.longVersionCode, signerDigests(it)) },
                    expectedPackage = c.packageName, pathCode = p.code,
                    installedCode = WearState.installedVersionCode(c), installedSigners = signerDigests(installedInfo(c)),
                ),
            )
            if (verdict is WatchUpdateAccept.Verdict.Reject) {
                Log.i(TAG, "dropped $name (${p.code}): ${verdict.detail}")
                part.delete()
                if (verdict.reason == WatchUpdateAccept.Reason.SIGNER_MISMATCH) {
                    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("signing_mismatch_for", WearState.installedVersionCode(c)).apply()
                    mismatchState.value = true
                }
                report(c, UpdateStatusMessage.Stage.FAILED, p.code, reason = verdict.reason.status)
                return
            }
            part.renameTo(file(c))
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("code", p.code).putString("name", name).apply()
            stagedState.value = Staged(p.code, name)
            Log.i(TAG, "staged $name (${p.code}), ${file(c).length()} bytes, sha checked=${actualSha != null}")
            report(c, UpdateStatusMessage.Stage.RECEIVED, p.code, name = name)
            // Straight on to installing, so nobody has to open the app. Without the one-time grant the
            // app's card says so (and the phone shows the steps).
            if (allowed(c)) runCatching { install(c, file(c), fromUser = false) }.onFailure { Log.i(TAG, "auto-install failed: ${it.message}") }
            else {
                Log.i(TAG, "staged but installs are not allowed yet (needs the one-time appops grant)")
                report(c, UpdateStatusMessage.Stage.FAILED, p.code, reason = "install not allowed")
            }
        } catch (e: Exception) {
            Log.i(TAG, "staging $name failed: ${e.message}")
            part.delete()
            report(c, UpdateStatusMessage.Stage.FAILED, p.code, reason = "the watch could not stage the file")
        } finally {
            runCatching { Wearable.getChannelClient(c).close(channel) }
        }
    }

    /** Tells the phone where this update is (message to every connected node; the phone ignores it when it is not waiting). */
    fun report(c: Context, stage: UpdateStatusMessage.Stage, code: Long, name: String? = null, reason: String? = null) {
        val body = UpdateStatusMessage.encode(UpdateStatusMessage.of(stage, code, name, reason))
        Log.i(TAG, "status $stage code=$code reason=$reason")
        val app = c.applicationContext
        Wearable.getNodeClient(app).connectedNodes
            .addOnSuccessListener { nodes -> nodes.forEach { Wearable.getMessageClient(app).sendMessage(it.id, Protocol.PATH_UPDATE_STATUS, body) } }
            .addOnFailureListener { Log.i(TAG, "status not sent: ${it.message}") }
    }

    /**
     * The new build starting after an install: tells the phone "installed" (the old process is gone by then).
     * Call before [load], which forgets the staged update.
     */
    fun reportInstalledIfPending(c: Context) {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val code = prefs.getLong("code", 0)
        if (code == 0L || code > WearState.installedVersionCode(c)) return
        val name = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: prefs.getString("name", null)
        report(c, UpdateStatusMessage.Stage.INSTALLED, code, name = name)
    }

    /** Android's verdict on a failed install, passed on to the phone (called by [InstallResultReceiver]). */
    fun reportInstallFailure(c: Context, status: Int, message: String?) {
        val code = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("code", 0)
        report(c, UpdateStatusMessage.Stage.FAILED, code, reason = UpdateStatusMessage.installFailureReason(status, message))
    }

    private fun installedInfo(c: Context): PackageInfo? =
        runCatching { c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()

    /** sha256 hex digests of the certificates [info] was signed with; empty when they can't be read. */
    private fun signerDigests(info: PackageInfo?): List<String> = runCatching {
        val signers = info?.signingInfo?.apkContentsSigners ?: return@runCatching emptyList()
        signers.map { SigningCheck.digestHex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }
    }.getOrDefault(emptyList())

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
        val code = stagedState.value?.code ?: 0L
        report(c, UpdateStatusMessage.Stage.INSTALLING, code, name = stagedState.value?.name)
        try {
            installSession(c, f, fromUser)
        } catch (e: Exception) {
            report(c, UpdateStatusMessage.Stage.FAILED, code, reason = "install failed: ${e.message?.take(60) ?: e.javaClass.simpleName}")
            throw e
        }
    }

    private fun installSession(c: Context, f: File, fromUser: Boolean) {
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
            else -> {
                UpdateNotice.clear(c)
                WatchUpdates.reportInstallFailure(c, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            }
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
