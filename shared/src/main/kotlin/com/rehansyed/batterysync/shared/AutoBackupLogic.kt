package com.rehansyed.batterysync.shared

/**
 * Pure rules of the Google Drive (Android Auto Backup) backup. The files it takes are listed in the phone's and watch's
 * `data_extraction_rules.xml` / `backup_rules.xml`; [PHONE_EXCLUDED_PREFS] and [WEAR_EXCLUDED_PREFS] name what those files leave
 * out, and a test keeps the two in step. Pairing keys and the Automate token ARE backed up (Rehan's call), but only through an
 * end-to-end encrypted cloud backup or a device-to-device transfer, never an unencrypted upload.
 */
object AutoBackupLogic {
    /** Android's Auto Backup quota is 25 MB per app; the settings, names and keys are tiny, so the database gets most of it. */
    const val DB_BUDGET_BYTES: Long = 18L * 1024 * 1024

    /** SharedPreferences files (without .xml) the phone leaves out: update-check state, widget ids of the old phone, transient state, the Home Assistant link (its token cannot be restored). */
    val PHONE_EXCLUDED_PREFS: List<String> = listOf("app-update", "widget-config", "priority-signals", "home_assistant", "shizuku", "mac-backoff", "status_check", "watch-backlog")

    /** The watch's own update state and bookkeeping. */
    val WEAR_EXCLUDED_PREFS: List<String> = listOf("watch-update", "watch-backup", "test-variant", "watch-backlog-sync")

    /**
     * Whether the database goes into this backup. Over [DB_BUDGET_BYTES] the cloud backup leaves it out (and still keeps the small
     * stores) so the 25 MB quota is never hit, which would stop the whole backup silently. A device-to-device transfer has no quota.
     */
    fun includeDatabase(dbBytes: Long, deviceTransfer: Boolean): Boolean = deviceTransfer || dbBytes <= DB_BUDGET_BYTES

    /** What the backup agent records in the no-backup folder for the Settings line. */
    data class State(
        val lastRunMs: Long = 0,
        val dbBytes: Long = 0,
        val dbSkipped: Boolean = false,
        val quotaExceeded: Boolean = false,
        val restoredMs: Long = 0,
        /** The last run found no way to encrypt the cloud copy (no screen lock), so it saved nothing. */
        val needsLock: Boolean = false,
    ) {
        fun encode(): String = listOf("lastRunMs=$lastRunMs", "dbBytes=$dbBytes", "dbSkipped=$dbSkipped", "quotaExceeded=$quotaExceeded", "restoredMs=$restoredMs", "needsLock=$needsLock").joinToString("\n")

        companion object {
            fun decode(text: String?): State {
                val m = text.orEmpty().lines().mapNotNull { l -> l.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
                return State(
                    lastRunMs = m["lastRunMs"]?.toLongOrNull() ?: 0,
                    dbBytes = m["dbBytes"]?.toLongOrNull() ?: 0,
                    dbSkipped = m["dbSkipped"] == "true",
                    quotaExceeded = m["quotaExceeded"] == "true",
                    restoredMs = m["restoredMs"]?.toLongOrNull() ?: 0,
                    needsLock = m["needsLock"] == "true",
                )
            }
        }
    }

    /** The Settings line: the one most useful fact about the Google backup. */
    fun statusLine(s: State, nowMs: Long): String {
        val parts = ArrayList<String>()
        parts += if (s.lastRunMs <= 0) "No backup has run from this phone yet. Android backs up about once a day while the phone is charging, idle and on Wi-Fi, if Google backup is on."
        else "Last backup ${ago(nowMs - s.lastRunMs)}."
        if (s.needsLock) parts += "Backup is paused: Android only uploads this app's backup (it holds your Mac pairings) when it can be encrypted, which needs a screen lock."
        if (s.quotaExceeded) parts += "Android's 25 MB limit was reached: the last good backup is kept, newer data is not saved."
        else if (s.dbSkipped) parts += "The reading history is ${s.dbBytes / (1024 * 1024)} MB, over the ${DB_BUDGET_BYTES / (1024 * 1024)} MB the backup can hold, so it is left out. Settings, names and pairings are still saved."
        if (s.restoredMs > 0) parts += "This phone was restored from a Google backup ${ago(nowMs - s.restoredMs)}. Home Assistant needs its link set up again."
        return parts.joinToString(" ")
    }

    internal fun ago(diffMs: Long): String {
        val min = (diffMs / 60_000).coerceAtLeast(0)
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 60 * 48 -> "${min / 60} h ago"
            else -> "${min / (60 * 24)} days ago"
        }
    }
}
