package com.rehansyed.batterysync.shared

/**
 * When a device's reading is stored (the phone's history rows) or re-sent (the watch's report), so the chart has
 * a point at least every 15 minutes even while the level and the charge state stand still (a watch sitting on its
 * charger at 100 %), and never repeats an identical reading inside that window.
 *
 * [JITTER_MS] lets a 15-minute periodic worker that fires a little early still count as due, otherwise its next
 * report would be dropped and the line would show a 30-minute hole.
 */
object ReadingStoreRule {
    const val REPEAT_MS = 15 * 60_000L
    const val JITTER_MS = 60_000L

    /** True once [REPEAT_MS] (less the jitter allowance) has passed since [lastAtMs]; also true when nothing was stored yet. */
    fun repeatDue(lastAtMs: Long?, nowMs: Long): Boolean = lastAtMs == null || nowMs - lastAtMs >= REPEAT_MS - JITTER_MS

    /**
     * Whether to store a reading of [level] and [chargeState] at [atMs], given the device's last stored row
     * ([lastAtMs], [lastLevel], [lastChargeState]; all null when there is none): yes when there is none, when the
     * level or the charge state changed, or when the identical row is due again.
     */
    fun shouldStore(
        lastAtMs: Long?, lastLevel: Int?, lastChargeState: String?,
        level: Int, chargeState: String, atMs: Long,
    ): Boolean {
        if (lastAtMs == null || lastLevel == null || lastChargeState == null) return true
        if (lastLevel != level || lastChargeState != chargeState) return true
        return repeatDue(lastAtMs, atMs)
    }
}
