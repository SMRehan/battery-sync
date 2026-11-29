package com.rehansyed.batterysync.privileged

import android.content.Context
import android.content.Intent
import com.rehansyed.batterysync.shared.AutomateStatus
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * State of the optional Automate privileged source (automate-flows/battery-info, contract v1).
 *
 * Holds the per-install token, the last valid broadcast, the last token mismatch and the
 * latest payload, and derives the Data source banner from them.
 */
class PrivilegedStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("privileged", Context.MODE_PRIVATE)

    /** 128 random bits as 32 hex chars, generated once per install. */
    val token: String
        get() = prefs.getString(KEY_TOKEN, null) ?: newToken().also { prefs.edit().putString(KEY_TOKEN, it).apply() }

    fun regenerateToken(): String = newToken().also { prefs.edit().putString(KEY_TOKEN, it).apply() }

    fun tokenMatches(candidate: String?): Boolean =
        candidate != null && MessageDigest.isEqual(candidate.toByteArray(), token.toByteArray())

    val lastValidMs: Long get() = prefs.getLong(KEY_LAST_VALID, 0)
    val lastMismatchMs: Long get() = prefs.getLong(KEY_LAST_MISMATCH, 0)
    val lastIntervalS: Int get() = prefs.getInt(KEY_INTERVAL, 900)
    val lastPrivileged: Boolean get() = prefs.getBoolean(KEY_PRIVILEGED, false)
    val lastError: String? get() = prefs.getString(KEY_ERROR, null)
    val lastPayload: String? get() = prefs.getString(KEY_PAYLOAD, null)
    val lastPayloadMs: Long get() = prefs.getLong(KEY_PAYLOAD_MS, 0)

    fun recordMismatch(nowMs: Long) = prefs.edit().putLong(KEY_LAST_MISMATCH, nowMs).apply()

    fun recordValid(nowMs: Long, intervalS: Int, privileged: Boolean, payload: String?, error: String?) {
        prefs.edit().apply {
            putLong(KEY_LAST_VALID, nowMs)
            putInt(KEY_INTERVAL, intervalS)
            putBoolean(KEY_PRIVILEGED, privileged)
            putString(KEY_ERROR, error)
            if (payload != null) { putString(KEY_PAYLOAD, payload); putLong(KEY_PAYLOAD_MS, nowMs) }
        }.apply()
    }

    /** Banner for the Data source and Devices screens (DESIGN.md SourceBanner). */
    enum class Banner { NONE, PRIVILEGED_OFF, NO_DATA, WRONG_TOKEN, PERMISSION_MISSING, NEVER_CONNECTED }

    fun banner(nowMs: Long, grantMissing: Boolean): Banner = when {
        lastValidMs == 0L && lastMismatchMs == 0L -> Banner.NEVER_CONNECTED
        lastMismatchMs > lastValidMs -> Banner.WRONG_TOKEN
        // Automate's inexact Delay can stretch to ~2× under Doze: allow 3 × 2 × interval.
        nowMs - lastValidMs > 6L * lastIntervalS * 1000 -> Banner.NO_DATA
        !lastPrivileged -> Banner.PRIVILEGED_OFF
        grantMissing -> Banner.PERMISSION_MISSING
        else -> Banner.NONE
    }

    /** Connection status for the Data source card and the Settings row (same rules as [banner]). */
    fun status(nowMs: Long, grantMissing: Boolean, checkingSinceMs: Long = 0): AutomateStatus = AutomateStatus.of(
        lastValidMs, lastMismatchMs, lastIntervalS, lastPrivileged, grantMissing, nowMs, checkingSinceMs, lastError,
    )

    private fun newToken(): String {
        val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val ACTION_DATA = "com.rehansyed.batterysync.action.PRIVILEGED_DATA"
        const val ACTION_REQUEST = "com.rehansyed.batterysync.action.PRIVILEGED_REQUEST"
        const val AUTOMATE_PACKAGE = "com.llamalab.automate"

        private const val KEY_TOKEN = "token"
        private const val KEY_LAST_VALID = "last_valid_ms"
        private const val KEY_LAST_MISMATCH = "last_mismatch_ms"
        private const val KEY_INTERVAL = "interval_s"
        private const val KEY_PRIVILEGED = "privileged"
        private const val KEY_ERROR = "error"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_PAYLOAD_MS = "payload_ms"

        /** App → flow "send now" (explicit to Automate; no token needed, see contract). */
        fun requestNow(context: Context, reason: String = "request") {
            val intent = Intent(ACTION_REQUEST).setPackage(AUTOMATE_PACKAGE).putExtra("reason", reason)
            runCatching { context.sendBroadcast(intent) }
        }
    }
}
