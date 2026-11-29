package com.rehansyed.batterysync.shared

/**
 * Sideload self-update rules (sideload build only; Play updates through the Store).
 *
 * Releases are GitHub Releases whose assets are named `battery-sync-phone-<code>.apk` and
 * `battery-sync-watch-<code>.apk`, where `<code>` is the version code (CI run number).
 */
object UpdateRules {
    /** The package of both apps (phone and watch share it). */
    const val PACKAGE = "com.rehansyed.batterysync"

    /** Largest APK either device will download or accept. */
    const val MAX_DOWNLOAD_BYTES = 50L * 1024 * 1024

    /** The GitHub check runs at most this often (unless forced), and again this long after a failure. */
    const val CHECK_INTERVAL_MS = 6 * 3_600_000L
    const val FAILURE_BACKOFF_MS = 6 * 3_600_000L

    /** Generic on purpose: no app version, no device identifier. */
    const val USER_AGENT = "battery-sync-updater"

    /** Wear OS has no "Install unknown apps" screen: this grant is run once per watch from a computer (it survives updates). */
    const val ALLOW_INSTALLS_COMMAND = "adb shell appops set $PACKAGE REQUEST_INSTALL_PACKAGES allow"

    private val assetName = Regex("""battery-sync-(phone|watch)-(\d+)\.apk""")

    /** One release asset. */
    data class Asset(val name: String, val url: String)

    /** The parts of a GitHub release battery-sync cares about. */
    data class Release(
        val tag: String,
        val notes: String,
        val pageUrl: String,
        val phoneCode: Long?,
        val phoneUrl: String?,
        val watchCode: Long?,
        val watchUrl: String?,
    ) {
        /** "v0.2.0" → "0.2.0". */
        val versionName: String get() = tag.removePrefix("v")
    }

    /** Builds a [Release] from its tag, notes, page and assets; unknown assets are ignored. */
    fun release(tag: String, notes: String, pageUrl: String, assets: List<Asset>): Release {
        fun find(kind: String) = assets.mapNotNull { a ->
            assetName.matchEntire(a.name)?.takeIf { it.groupValues[1] == kind }?.let { it.groupValues[2].toLong() to a.url }
        }.maxByOrNull { it.first }
        val phone = find("phone")
        val watch = find("watch")
        return Release(tag, notes, pageUrl, phone?.first, phone?.second, watch?.first, watch?.second)
    }

    /** Offer the phone download only when the release's phone build is newer than this one. */
    fun offerPhone(release: Release?, installedCode: Long): Boolean =
        release?.phoneCode != null && release.phoneUrl != null && release.phoneCode > installedCode

    /**
     * Offer "Send to watch" only when there is a watch running battery-sync and the release's
     * watch build is newer than what that watch reported. A watch that never reported a version
     * runs a build from before version reporting, so it is behind by definition.
     *
     * @param watchKnown a watch with battery-sync has reported to this phone at least once.
     * @param watchCode the version code the watch last reported, or null if it never did.
     */
    fun offerWatch(release: Release?, watchKnown: Boolean, watchCode: Long?): Boolean {
        val code = release?.watchCode ?: return false
        if (release.watchUrl == null || !watchKnown) return false
        return watchCode == null || code > watchCode
    }

    /** Only GitHub release hosts may serve an update (the URL comes from the API response). */
    fun isAllowedDownloadUrl(url: String): Boolean =
        url.startsWith("https://github.com/") ||
            url.startsWith("https://objects.githubusercontent.com/") ||
            url.startsWith("https://release-assets.githubusercontent.com/")

    /** True when [bytes] is a plausible APK size: not empty and not over [MAX_DOWNLOAD_BYTES]. */
    fun withinSizeCap(bytes: Long): Boolean = bytes in 1..MAX_DOWNLOAD_BYTES

    /** A downloaded file is the update only when it is this app at exactly the release's version code. */
    fun isExpectedArchive(foundPackage: String?, foundCode: Long?, expectedPackage: String, expectedCode: Long): Boolean =
        foundPackage == expectedPackage && foundCode == expectedCode

    /** True when [candidate] is a higher version code than [installed]; a missing code is never newer. */
    fun isNewer(candidate: Long?, installed: Long): Boolean = candidate != null && candidate > installed

    /**
     * Whether the GitHub check should run now. A forced check always runs. Otherwise it waits
     * [CHECK_INTERVAL_MS] after the last check and [FAILURE_BACKOFF_MS] after the last failure
     * (0 = never). A clock that moved backwards counts as due.
     */
    fun shouldCheck(lastCheckMs: Long, lastFailureMs: Long, nowMs: Long, force: Boolean): Boolean {
        if (force) return true
        fun recent(at: Long, window: Long) = at > 0 && nowMs - at in 0 until window
        return !recent(lastCheckMs, CHECK_INTERVAL_MS) && !recent(lastFailureMs, FAILURE_BACKOFF_MS)
    }

    /** What an HTTP answer from the releases API means. */
    enum class CheckOutcome { RELEASE, NO_RELEASE, FAILED }

    /** 200 is a release; 404 means no release has been published yet (not an error); anything else failed. */
    fun outcomeForHttp(code: Int): CheckOutcome = when (code) {
        200 -> CheckOutcome.RELEASE
        404 -> CheckOutcome.NO_RELEASE
        else -> CheckOutcome.FAILED
    }

    /** What to do with the confirmation screen Android asks for (STATUS_PENDING_USER_ACTION). */
    enum class PendingRoute { START_NOW, NOTIFY }

    /** An app in front may open the screen; a background app may not (Android blocks it), so it posts a notification. */
    fun routePending(appOpen: Boolean): PendingRoute = if (appOpen) PendingRoute.START_NOW else PendingRoute.NOTIFY
}
