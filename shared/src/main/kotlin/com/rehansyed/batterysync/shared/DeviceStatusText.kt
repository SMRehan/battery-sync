package com.rehansyed.batterysync.shared

/**
 * The link part of a device's status line, one rule for every surface. "Connected" is the audio
 * link; "seen" is the newest reading from any source ([DisplayRules.readingMs]). Earbuds in their
 * case have no link but Fast Pair still broadcasts their levels, so a fresh reading with no link
 * reads "In case · updated 8 min ago" or "Nearby · not connected · updated 8 min ago", and
 * "Not connected · 6 h ago" is kept for a device nothing has been heard from since the link dropped.
 */
object DeviceStatusText {
    enum class Link { CONNECTED, IN_CASE, NEARBY, NOT_CONNECTED }

    /** A bud that is charging, or a case that reports a level, while the link is down: the buds are in the case. */
    fun inCase(s: BatteryState): Boolean =
        s.kind == DeviceKind.EARBUDS &&
            (s.leftCharging == true || s.rightCharging == true || BudsText.level(s, BudPart.CASE) != null)

    fun link(s: BatteryState, nowMs: Long): Link = when {
        s.connected -> Link.CONNECTED
        DisplayRules.isStale(s, nowMs) -> Link.NOT_CONNECTED
        inCase(s) -> Link.IN_CASE
        else -> Link.NEARBY
    }

    private fun updated(ageMs: Long): String =
        if (ageMs < 60_000) "updated just now" else "updated ${BudsRow.ago(ageMs)}"

    /**
     * "In case · updated 8 min ago", "Nearby · not connected · updated 8 min ago", "Not connected · 6 h ago"; null while connected.
     * [lastSeenOn] names the source that last saw a device that is not connected, with the one age: "Not connected · last seen on Mac mini 6 h ago".
     */
    fun head(s: BatteryState, nowMs: Long, lastSeenOn: String? = null): String? {
        val age = DisplayRules.ageMs(s, nowMs)
        return when (link(s, nowMs)) {
            Link.CONNECTED -> null
            Link.IN_CASE -> "In case · ${updated(age)}"
            Link.NEARBY -> "Nearby · not connected · ${updated(age)}"
            Link.NOT_CONNECTED -> "Not connected · " + (lastSeenOn?.let { "last seen on $it " }.orEmpty()) + BudsRow.ago(age)
        }
    }

    /** Compact form for small surfaces ("In case · 8m ago"); null while connected or not connected (those keep their own age text). */
    fun compact(s: BatteryState, nowMs: Long): String? {
        val age = DisplayRules.ageMs(s, nowMs)
        val ago = if (age < 60_000) "just now" else "${DisplayRules.shortAge(age)} ago"
        return when (link(s, nowMs)) {
            Link.IN_CASE -> "In case · $ago"
            Link.NEARBY -> "Nearby · $ago"
            else -> null
        }
    }

    /**
     * The status line of a Home Assistant device, which has no link of its own, only the age of Home Assistant's
     * reading: "Updated 1 h ago", "Charging · updated 4 min ago", "Low · updated just now", and
     * "Unavailable in Home Assistant · 6 h ago" while Home Assistant marks the sensor unavailable.
     */
    fun homeAssistant(s: BatteryState, nowMs: Long, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL): String {
        val age = DisplayRules.ageMs(s, nowMs)
        if (!s.connected) return "Unavailable in Home Assistant · ${BudsRow.ago(age)}"
        val first = when {
            ChargeDisplay.of(s, nowMs) == ChargeDisplay.Kind.FULL_ON_CHARGER -> "Full"
            ChargeDisplay.of(s, nowMs) == ChargeDisplay.Kind.PLUGGED -> ChargeDisplay.PLUGGED_TEXT
            ChargeDisplay.of(s, nowMs) == ChargeDisplay.Kind.CHARGING -> ChargeDisplay.CHARGING_TEXT
            !s.isCharging && !DisplayRules.displayPlugged(s, nowMs) && s.level <= lowLevel -> "Low"
            else -> null
        }
        // "Checked 6 min ago · unchanged since 14:20": the last good read of Home Assistant apart from when its value last changed.
        val fresh = HaFill.text(s.timestampMs, s.haCheckedAtMs, nowMs)
        return if (first == null) fresh else "$first · ${fresh.replaceFirstChar { it.lowercase() }}"
    }
}
