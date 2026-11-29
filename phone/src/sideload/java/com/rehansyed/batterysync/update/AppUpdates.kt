package com.rehansyed.batterysync.update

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
import android.provider.Settings
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.BuildConfig
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.SigningCheck
import com.rehansyed.batterysync.shared.UpdateProgress
import com.rehansyed.batterysync.shared.UpdateRules
import com.rehansyed.batterysync.shared.UpdateStatusMessage
import com.rehansyed.batterysync.shared.UpdateStatusText
import com.rehansyed.batterysync.shared.WatchSendFlow
import com.rehansyed.batterysync.shared.WatchUpdateAccept
import com.rehansyed.batterysync.ui.MainActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Sideload build: checks GitHub Releases for a newer build (when the app opens or comes back, at most
 * every 6 hours, and only with the setting on), updates this app in the app itself, and sends the watch
 * app to the watch over the Data Layer. The Play build has a no-op twin; Play updates through the Store.
 *
 * Phone self-update: download in the app (GitHub hosts only, 50 MB cap), check the file is this app at the
 * release's version code, and install through a PackageInstaller session with USER_ACTION_NOT_REQUIRED
 * (Android 12+): once this app has installed itself, later updates need no confirmation.
 * Pattern from prayer-times-android `PhoneUpdater.kt` / `WatchUpdateSender.kt`.
 */
object AppUpdates {
    const val SUPPORTED = true
    private const val TAG = "AppUpdates"
    private const val PREFS = "app-update"
    private const val SEND_TIMEOUT_MS = 600_000L

    private val releaseState = MutableStateFlow<UpdateRules.Release?>(null)
    val release: StateFlow<UpdateRules.Release?> = releaseState

    private val sendState = MutableStateFlow<String?>(null)

    /** Last "Send to watch" outcome as a sentence for the card, or null. */
    val sendStatus: StateFlow<String?> = sendState

    private val flowState = MutableStateFlow<WatchSendFlow.State?>(null)

    /**
     * Where the running or just-finished "Send to watch" is ([WatchSendFlow]): download, send percent, the
     * watch's own status messages, installed or failed. Null when none runs; cleared a few seconds after
     * "installed". The banner renders it.
     */
    val watchFlow: StateFlow<WatchSendFlow.State?> = flowState

    private val flowLock = Any()
    private var dismissJob: kotlinx.coroutines.Job? = null

    private fun flowStart(versionName: String, code: Long) {
        synchronized(flowLock) { flowState.value = WatchSendFlow.start(versionName, code, System.currentTimeMillis()) }
        dismissJob?.cancel()
        // The clock for the "no status from the watch" rule; also the auto-dismiss of "Watch updated to X".
        dismissJob = scope.launch {
            while (isActive) {
                delay(5_000)
                val s = flowEvent(WatchSendFlow.Event.Tick) ?: break
                if (s.stage == WatchSendFlow.Stage.FAILED) break
                if (s.stage == WatchSendFlow.Stage.INSTALLED) {
                    delay(WatchSendFlow.DONE_SHOW_MS)
                    synchronized(flowLock) { if (flowState.value?.stage == WatchSendFlow.Stage.INSTALLED) flowState.value = null }
                    break
                }
            }
        }
    }

    /** Feeds [e] to the flow; no-op (null) when none runs. Returns the new state. */
    private fun flowEvent(e: WatchSendFlow.Event): WatchSendFlow.State? = synchronized(flowLock) {
        val cur = flowState.value ?: return null
        val next = WatchSendFlow.reduce(cur, e, System.currentTimeMillis())
        if (next != cur) flowState.value = next
        next
    }

    /** The watch's status message (called by the phone's listener service). Ignored when no send runs here. */
    fun onWatchStatus(payload: ByteArray) {
        val m = UpdateStatusMessage.decode(payload) ?: return
        Log.i(TAG, "watch status ${m.stage} code=${m.code} reason=${m.reason}")
        val s = flowEvent(WatchSendFlow.Event.Status(m))
        if (s?.stage == WatchSendFlow.Stage.INSTALLED) dismissAfterDone()
    }

    private fun dismissAfterDone() {
        scope.launch {
            delay(WatchSendFlow.DONE_SHOW_MS)
            synchronized(flowLock) { if (flowState.value?.stage == WatchSendFlow.Stage.INSTALLED) flowState.value = null }
        }
    }

    private val phoneState = MutableStateFlow<String?>(null)

    /** Last "Update" (phone) outcome as a sentence for the card, or null. */
    val phoneStatus: StateFlow<String?> = phoneState

    private val progressState = MutableStateFlow<Int?>(null)

    /** Percent (0..100) of the APK download that is running, null when none runs or the size is unknown. */
    val downloadProgress: StateFlow<Int?> = progressState

    private val mismatchState = MutableStateFlow(false)

    /**
     * True when a release APK was found signed by someone else than the installed copy (found after
     * downloading it, kept across restarts, forgotten once another build is installed). The install is
     * never started then: Android would refuse it.
     */
    val signingMismatch: StateFlow<Boolean> = mismatchState

    /** The watch battery-sync runs on, as last reported by a watch that is connected right now. */
    data class WatchInfo(val code: Long?, val name: String?, val installAllowed: Boolean?)

    private val watchState = MutableStateFlow<WatchInfo?>(null)

    /** Null when no watch is connected or none has reported: a watch that was unpaired never counts. */
    val watch: StateFlow<WatchInfo?> = watchState

    /** This phone build's version code. */
    val installedCode: Long get() = BuildConfig.VERSION_CODE.toLong()

    private val checkLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var startedActivities = 0

    /** True while an activity of this app is on screen: only then may a confirmation screen be opened. */
    val appOpen: Boolean get() = startedActivities > 0

    /**
     * Called once from the Application: tracks whether the app is open, and checks for an update (and
     * reads the connected watch's version) each time the app comes to the front.
     */
    fun init(app: Application) {
        load(app)
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { startedActivities++ }
            override fun onActivityStopped(activity: Activity) { if (startedActivities > 0) startedActivities-- }
            override fun onActivityResumed(activity: Activity) {
                scope.launch {
                    refreshWatch(app)
                    val on = runCatching { SettingsStore(app).current().updateCheck }.getOrDefault(true)
                    if (on) checkIfDue(app)
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Restores the last known release so the card shows without a network call. */
    fun load(c: Context) {
        val json = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("release", null) ?: return
        releaseState.value = parse(json)
        mismatchState.value = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("signing_mismatch_for", 0) == installedCode
    }

    /**
     * Checks GitHub when [UpdateRules.shouldCheck] says so (at most every 6 hours, 6 hours after a
     * failure, always when [force]). Never throws. A 404 is "no release yet", not a failure.
     * Returns what the check found, or null when it was skipped (not due, or no repo).
     */
    suspend fun checkIfDue(c: Context, force: Boolean = false): UpdateStatusText.Check? = checkLock.withLock {
        val repo = BuildConfig.UPDATE_REPO.ifEmpty { return@withLock null }
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!UpdateRules.shouldCheck(prefs.getLong("checked_at", 0), prefs.getLong("failed_at", 0), now, force)) return@withLock null
        val outcome = withContext(Dispatchers.IO) {
            runCatching { fetchLatest("https://api.github.com/repos/$repo/releases/latest") }
                .onFailure { Log.i(TAG, "check failed: ${it.message}") }
        }
        val failure = outcome.exceptionOrNull()
        if (failure != null) {
            prefs.edit().putLong("failed_at", now).apply()
            return@withLock UpdateStatusText.Check(null, now, reason(failure))
        }
        val body = outcome.getOrNull()
        if (body == null) { // 404: nothing published yet
            prefs.edit().putLong("checked_at", now).remove("failed_at").remove("release").apply()
            releaseState.value = null
            return@withLock UpdateStatusText.Check(null, now, noRelease = true)
        }
        prefs.edit().putLong("checked_at", now).remove("failed_at").putString("release", body).apply()
        val parsed = parse(body)
        releaseState.value = parsed
        if (parsed != null) UpdateNotice.postOutOnce(c, prefs, parsed)
        UpdateStatusText.Check(parsed, now)
    }

    private fun reason(e: Throwable): String {
        val http = Regex("""HTTP (\d+)""").matchEntire(e.message.orEmpty())?.groupValues?.get(1)?.toInt()
        return when {
            http != null -> UpdateStatusText.httpReason(http)
            e is IOException -> "no connection"
            else -> e.message ?: "unknown error"
        }
    }

    /** Fallback: opens the phone APK in the browser; Android then asks to install it. */
    fun openPhoneDownload(c: Context, release: UpdateRules.Release) {
        val url = release.phoneUrl?.takeIf(UpdateRules::isAllowedDownloadUrl) ?: return
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openReleasePage(c: Context, release: UpdateRules.Release) {
        if (!release.pageUrl.startsWith("https://github.com/")) return
        c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.pageUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Updates this app: downloads the release's phone APK, checks it, and hands it to Android's
     * installer. If "Install unknown apps" isn't allowed for battery-sync yet, opens that settings
     * screen instead. Updates [phoneStatus].
     */
    suspend fun installPhone(c: Context, release: UpdateRules.Release) {
        val url = release.phoneUrl?.takeIf(UpdateRules::isAllowedDownloadUrl)
        val code = release.phoneCode
        if (url == null || code == null) { phoneState.value = "This release has no phone app."; return }
        if (!c.packageManager.canRequestPackageInstalls()) {
            phoneState.value = "Allow installs from battery-sync on the screen that opened, then tap Update again."
            runCatching {
                c.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { phoneState.value = "Allow installs from battery-sync in Settings, or use Download in browser." }
            return
        }
        phoneState.value = "Downloading the phone app…"
        val apk = File(c.cacheDir, "phone-update.apk")
        try {
            withContext(Dispatchers.IO) { download(url, apk) }
            phoneState.value = "Installing…" // the banner leaves its download percent here
            @Suppress("DEPRECATION")
            val info = c.packageManager.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES)
            if (!UpdateRules.isExpectedArchive(info?.packageName, info?.longVersionCode, c.packageName, code)) {
                phoneState.value = "The downloaded file isn't battery-sync $code. Nothing was installed."
                return
            }
            if (!SigningCheck.sameSigner(signerDigests(installedInfo(c)), signerDigests(info))) {
                Log.i(TAG, "signing mismatch: installed copy is signed by another key than release $code")
                c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("signing_mismatch_for", installedCode).apply()
                mismatchState.value = true
                phoneState.value = null
                return
            }
            withContext(Dispatchers.IO) { startInstall(c, apk) }
            phoneState.value = "Installing… Android may ask you to confirm."
        } catch (e: Exception) {
            Log.i(TAG, "phone update failed: ${e.message}")
            phoneState.value = "Update failed. Check the connection and try again, or use Download in browser."
        } finally {
            apk.delete()
        }
    }

    private fun installedInfo(c: Context): PackageInfo? =
        runCatching { c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_SIGNING_CERTIFICATES) }.getOrNull()

    /** sha256 hex digests of the certificates [info] was signed with; empty when they can't be read. */
    private fun signerDigests(info: PackageInfo?): List<String> = runCatching {
        val signers = info?.signingInfo?.apkContentsSigners ?: return@runCatching emptyList()
        signers.map { SigningCheck.digestHex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }
    }.getOrDefault(emptyList())

    private fun startInstall(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            setSize(apk.length())
            // No confirmation once this app is the installer of record (it installed the build that's there).
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            apk.inputStream().use { input ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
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
        Log.i(TAG, "install session $id committed (${apk.length()} bytes)")
    }

    /** Android's answer to the phone's own install (called by [InstallResultReceiver]). */
    internal fun onInstallStatus(c: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "install status $status: $message")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                when (UpdateRules.routePending(appOpen)) {
                    UpdateRules.PendingRoute.START_NOW ->
                        runCatching { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { Log.i(TAG, "confirmation not shown: ${it.message}"); UpdateNotice.post(c, confirm) }
                    UpdateRules.PendingRoute.NOTIFY -> UpdateNotice.post(c, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> { UpdateNotice.clear(c); phoneState.value = null }
            PackageInstaller.STATUS_FAILURE_ABORTED -> { UpdateNotice.clear(c); phoneState.value = "Update cancelled." }
            else -> { UpdateNotice.clear(c); phoneState.value = "Android couldn't install it${message?.let { ": $it" }.orEmpty()}. Try Download in browser." }
        }
    }

    /**
     * Reads the version of the watch(es) connected right now: the watch's own battery report is a Data
     * Layer item whose host is the watch's node id, and an item from a watch that was unpaired lingers,
     * so only items from currently connected nodes count (the oldest build wins). Never throws.
     */
    suspend fun refreshWatch(c: Context) {
        watchState.value = runCatching {
            val nodes = withTimeout(10_000) { Wearable.getNodeClient(c).connectedNodes.await() }.map { it.id }.toSet()
            if (nodes.isEmpty()) return@runCatching null
            val items = withTimeout(10_000) { Wearable.getDataClient(c).getDataItems(Uri.parse("wear://*${Protocol.PATH_WATCH_BATTERY}")).await() }
            try {
                var best: WatchInfo? = null
                for (item in items) {
                    if (item.uri.host !in nodes) continue
                    val bytes = DataMapItem.fromDataItem(item).dataMap.getByteArray(Protocol.KEY_PAYLOAD) ?: continue
                    val s = Protocol.decodeState(bytes) ?: continue
                    val info = WatchInfo(s.appVersionCode, s.appVersionName, s.appInstallAllowed)
                    if (best == null || (info.code ?: 0L) < (best.code ?: 0L)) best = info
                }
                best
            } finally {
                items.release()
            }
        }.onFailure { Log.i(TAG, "watch version not read: ${it.message}") }.getOrNull()
        // A watch that now runs the target version is the surest "installed", even if its status message was lost.
        val s = flowEvent(WatchSendFlow.Event.WatchVersion(watchState.value?.code))
        if (s?.stage == WatchSendFlow.Stage.INSTALLED) dismissAfterDone()
    }

    /**
     * Downloads the release's watch APK, checks it is this app at the expected version, and
     * streams it to every reachable watch running battery-sync. Updates [sendStatus].
     */
    suspend fun sendToWatch(c: Context, release: UpdateRules.Release) {
        val url = release.watchUrl?.takeIf(UpdateRules::isAllowedDownloadUrl)
        val code = release.watchCode
        if (url == null || code == null) { sendState.value = "This release has no watch app."; return }
        sendState.value = "Downloading the watch app…"
        sendFailure = null
        flowStart(release.versionName, code)
        val apk = File(c.cacheDir, "watch-update.apk")
        try {
            withContext(Dispatchers.IO) { download(url, apk) { p -> flowEvent(WatchSendFlow.Event.Downloading(p)) } }
            @Suppress("DEPRECATION")
            val info = c.packageManager.getPackageArchiveInfo(apk.path, 0)
            if (!UpdateRules.isExpectedArchive(info?.packageName, info?.longVersionCode, c.packageName, code)) {
                sendState.value = "The downloaded file isn't battery-sync $code. Nothing was sent."
                flowEvent(WatchSendFlow.Event.SendFailed("the download is not battery-sync $code"))
                return
            }
            val sent = pushToWatches(c, apk, code, release.versionName)
            sendState.value = if (sent > 0) "Sent. The watch installs it now. If it asks, tap the notification on the watch."
            else "Couldn't send to the watch. Try again."
            if (sent <= 0) flowEvent(WatchSendFlow.Event.SendFailed(sendFailure ?: "couldn't send to the watch"))
        } catch (e: Exception) {
            Log.i(TAG, "send failed: ${e.message}")
            sendState.value = "Download failed. Check the connection and try again."
            flowEvent(WatchSendFlow.Event.SendFailed("download failed, check the connection"))
        } finally {
            apk.delete()
        }
    }

    /** Why the last [pushToWatches] failed, as a short phrase for the banner (null when it did not). */
    @Volatile private var sendFailure: String? = null

    private const val STALL_MS = 30_000L

    private fun sha256Hex(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return SigningCheck.digestHex(md.digest())
    }

    /**
     * Opens a channel to every reachable battery-sync watch and sends [apk]; returns how many got it.
     *
     * Stream versus sendFile. When the app is on screen the file is written through
     * ChannelClient.getOutputStream in 64 KB chunks, so the bytes written give a real percent ([WatchSendFlow]).
     * Channel contract (Play services docs for ChannelClient): sendFile "is equivalent to calling
     * getOutputStream, reading from a file and writing into the OutputStream", and receiveFile "is equivalent to
     * calling getInputStream and writing to a file"; so the watch's receiveFile reads a stream written here
     * until we close the output stream, then onInputClosed(CLOSE_REASON_NORMAL) fires there. Closing the stream
     * is therefore what ends the file; on any failure the channel is closed instead (abnormal close), never the
     * stream, so a partial file is never read as complete. getOutputStream and sendFile are exclusive per channel,
     * so a fallback opens a second channel on the same path.
     * Fallback to sendFile (Play services moves the bytes itself, so it survives this process being frozen,
     * but gives no percent) when: the app is not on screen at the start, the app leaves the screen mid-stream,
     * a write stalls for 30 s, or the stream throws. The length and sha256 of the file are announced in the
     * channel path so the watch can verify what it got.
     */
    suspend fun pushToWatches(c: Context, apk: File, code: Long, versionName: String): Int {
        val nodes = withTimeout(20_000) {
            Wearable.getCapabilityClient(c).getCapability(Protocol.CAPABILITY_WEAR, CapabilityClient.FILTER_REACHABLE).await().nodes
        }
        if (nodes.isEmpty()) { sendState.value = "No watch with battery-sync is connected."; sendFailure = "no watch with battery-sync is connected"; return 0 }
        sendState.value = "Sending to the watch…"
        val length = apk.length()
        val path = WatchUpdateAccept.path(code, versionName, length, withContext(Dispatchers.IO) { sha256Hex(apk) })
        val channels = Wearable.getChannelClient(c)
        var sent = 0
        for (node in nodes) {
            var done = false
            if (appOpen) {
                runCatching {
                    withChannel(c, node.id, path) { channel, closed ->
                        sendStream(channels, channel, apk, length)
                        awaitClosed(closed)
                    }
                    done = true
                }.onFailure { Log.i(TAG, "stream to ${node.displayName} failed, falling back to sendFile: ${it.message}") }
                if (!done) delay(1_000) // let the watch see the abnormal close before a second channel opens
            }
            if (!done) {
                runCatching {
                    withChannel(c, node.id, path) { channel, closed ->
                        // Play services moves the bytes itself, so the watch app may be frozen meanwhile.
                        channels.sendFile(channel, Uri.fromFile(apk)).await()
                        awaitClosed(closed)
                    }
                    done = true
                }.onFailure { Log.i(TAG, "send to ${node.displayName} failed: ${it.message}"); sendFailure = "the transfer to the watch broke" }
            }
            if (done) { sent++; flowEvent(WatchSendFlow.Event.ChannelClosed) }
        }
        return sent
    }

    private suspend fun awaitClosed(closed: CompletableDeferred<Int>) {
        val reason = withTimeout(SEND_TIMEOUT_MS) { closed.await() }
        check(reason == ChannelClient.ChannelCallback.CLOSE_REASON_NORMAL) { "channel closed, reason $reason" }
    }

    /** Opens a channel to [nodeId] at [path], runs [block] with a deferred that completes when it closes, then always closes it. */
    private suspend fun withChannel(c: Context, nodeId: String, path: String, block: suspend (ChannelClient.Channel, CompletableDeferred<Int>) -> Unit) {
        val channels = Wearable.getChannelClient(c)
        val channel = withTimeout(20_000) { channels.openChannel(nodeId, path).await() }
        val closed = CompletableDeferred<Int>()
        val callback = object : ChannelClient.ChannelCallback() {
            override fun onChannelClosed(ch: ChannelClient.Channel, reason: Int, errorCode: Int) {
                if (ch.path == channel.path && ch.nodeId == channel.nodeId) closed.complete(reason)
            }

            override fun onOutputClosed(ch: ChannelClient.Channel, reason: Int, errorCode: Int) {
                if (ch.path == channel.path && ch.nodeId == channel.nodeId) closed.complete(reason)
            }
        }
        channels.registerChannelCallback(channel, callback).await()
        try {
            block(channel, closed)
        } finally {
            runCatching { channels.unregisterChannelCallback(channel, callback) }
            runCatching { channels.close(channel) }
        }
    }

    /** Writes [apk] to [channel]'s output stream in 64 KB chunks, publishing the percent; throws on a stall, a leave or an I/O error. */
    private suspend fun sendStream(channels: ChannelClient, channel: ChannelClient.Channel, apk: File, total: Long) {
        val out = channels.getOutputStream(channel).await()
        val tracker = UpdateProgress.Tracker(total)
        val lastWriteMs = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val watchdog = scope.launch {
            while (isActive) {
                delay(5_000)
                if (System.currentTimeMillis() - lastWriteMs.get() > STALL_MS) { runCatching { channels.close(channel) }; break }
            }
        }
        flowEvent(WatchSendFlow.Event.Sending(0))
        try {
            withContext(Dispatchers.IO) {
                apk.inputStream().use { input ->
                    UpdateProgress.copy(input, out, isCancelled = { !appOpen }, onBytes = { done ->
                        lastWriteMs.set(System.currentTimeMillis())
                        tracker.update(done)?.let { flowEvent(WatchSendFlow.Event.Sending(it)) }
                    })
                }
            }
        } finally {
            watchdog.cancel()
        }
    }

    private fun parse(json: String): UpdateRules.Release? = runCatching {
        val o = Protocol.json.parseToJsonElement(json).jsonObject
        val assets = (o["assets"] as? JsonArray).orEmpty().mapNotNull { a ->
            val ao = a as? JsonObject ?: return@mapNotNull null
            val name = ao["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val url = ao["browser_download_url"]?.jsonPrimitive?.content ?: return@mapNotNull null
            UpdateRules.Asset(name, url)
        }
        UpdateRules.release(
            tag = o["tag_name"]?.jsonPrimitive?.content.orEmpty(),
            notes = o["body"]?.jsonPrimitive?.content.orEmpty(),
            pageUrl = o["html_url"]?.jsonPrimitive?.content.orEmpty(),
            assets = assets,
        )
    }.getOrNull()

    /** The latest release as JSON, or null when GitHub says 404 (nothing published yet). Throws on any other failure. */
    private fun fetchLatest(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", UpdateRules.USER_AGENT)
        try {
            return when (UpdateRules.outcomeForHttp(conn.responseCode)) {
                UpdateRules.CheckOutcome.RELEASE -> conn.inputStream.bufferedReader().use { it.readText() }
                UpdateRules.CheckOutcome.NO_RELEASE -> null
                UpdateRules.CheckOutcome.FAILED -> error("HTTP ${conn.responseCode}")
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Downloads [url] to [to]. GitHub answers a release download with a redirect to its file host; the
     * redirects are followed by hand so every hop is checked against [UpdateRules.isAllowedDownloadUrl],
     * and the file may not exceed [UpdateRules.MAX_DOWNLOAD_BYTES]. Leaves nothing behind on failure.
     */
    private fun download(url: String, to: File, onPercent: (Int) -> Unit = {}) {
        try {
            var next = url
            repeat(5) {
                check(UpdateRules.isAllowedDownloadUrl(next)) { "download host not allowed" }
                val conn = URL(next).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000
                conn.readTimeout = 60_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", UpdateRules.USER_AGENT)
                try {
                    val code = conn.responseCode
                    if (code in 301..308 && code != 304) {
                        next = conn.getHeaderField("Location") ?: error("redirect without a location")
                        return@repeat
                    }
                    if (code != 200) error("HTTP $code")
                    if (conn.contentLengthLong > UpdateRules.MAX_DOWNLOAD_BYTES) error("too large")
                    var total = 0L
                    val size = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        to.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > UpdateRules.MAX_DOWNLOAD_BYTES) error("too large")
                                UpdateProgress.percent(total, size)?.let { progressState.value = it; onPercent(it) }
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    check(UpdateRules.withinSizeCap(total)) { "empty download" }
                    return
                } finally {
                    conn.disconnect()
                }
            }
            error("too many redirects")
        } catch (e: Exception) {
            to.delete()
            throw e
        } finally {
            progressState.value = null
        }
    }
}

/** Android's answer to the phone's own install. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) = AppUpdates.onInstallStatus(c.applicationContext, intent)
}

/** "battery-sync update ready · Tap to install": the way to the confirmation screen when the app is not in front. */
internal object UpdateNotice {
    private const val CHANNEL = "updates"
    private const val ID = 4701

    fun post(c: Context, confirm: Intent) {
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val tap = PendingIntent.getActivity(
            c, ID, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = android.app.Notification.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("battery-sync update ready")
            .setContentText("Tap to install")
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID, n) }.onFailure { Log.i("AppUpdates", "notice not posted: ${it.message}") }
    }

    fun clear(c: Context) {
        runCatching { c.getSystemService(android.app.NotificationManager::class.java).cancel(ID) }
    }

    private const val OUT_ID = 4702

    /**
     * A quiet "battery-sync X is out" (no sound, no vibration) that opens the Devices tab, where the update
     * card is. Once per release: the version code is remembered in [prefs]. Only for a release that is newer
     * for this phone, or for the watch the phone knows about.
     */
    fun postOutOnce(c: Context, prefs: android.content.SharedPreferences, release: UpdateRules.Release) {
        val watch = AppUpdates.watch.value
        val newer = UpdateRules.offerPhone(release, AppUpdates.installedCode) || UpdateRules.offerWatch(release, watch != null, watch?.code)
        val code = release.phoneCode ?: release.watchCode ?: return
        if (!newer || code <= prefs.getLong("notified_code", 0)) return
        val nm = c.getSystemService(android.app.NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return
        nm.createNotificationChannel(android.app.NotificationChannel(CHANNEL, "App updates", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(c, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_OPEN_UPDATES, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(c, OUT_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = androidx.core.app.NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("battery-sync ${release.versionName} is out")
            .setContentText("Tap to update")
            .setContentIntent(tap)
            .setSilent(true)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(OUT_ID, n) }
            .onSuccess { prefs.edit().putLong("notified_code", code).apply() }
            .onFailure { Log.i("AppUpdates", "release notice not posted: ${it.message}") }
    }
}
