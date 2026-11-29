package com.rehansyed.batterysync.shared

/** The words on the Settings "Mac" row (docs/mac-companion.md section 5). Pure, so the app and the tests share one source. */
object MacSettingsText {
    const val TITLE = "Mac"
    const val ADD = "Add Mac"
    const val FORGET = "Forget"
    const val ADD_SUB = "Show your Mac's battery and the devices connected to it."

    /** "just now", "4 min ago", "3 h ago", "2 d ago". */
    fun ago(ageMs: Long): String {
        val a = ageMs.coerceAtLeast(0)
        return when {
            a < 60_000L -> "just now"
            a < 3_600_000L -> "${a / 60_000L} min ago"
            a < 86_400_000L -> "${a / 3_600_000L} h ago"
            else -> "${a / 86_400_000L} d ago"
        }
    }

    /**
     * The row's text: "Add Mac" when none is paired, otherwise "<name> · last sync 4 min ago" (or "· not synced yet").
     * [lastSyncMs] 0 or negative means never.
     */
    fun line(pairedName: String?, lastSyncMs: Long, nowMs: Long): String {
        if (pairedName == null) return ADD
        val name = pairedName.trim().ifEmpty { "Mac" }
        return if (lastSyncMs <= 0L) "$name · not synced yet" else "$name · last sync ${ago(nowMs - lastSyncMs)}"
    }

    /** Forget dialog title and body. */
    fun forgetTitle(name: String): String = "Forget ${name.trim().ifEmpty { "this Mac" }}?"
    const val FORGET_BODY = "The phone stops syncing with it and deletes the pairing key. Its devices stay in the list until they go quiet. You can add the Mac again at any time."
}
