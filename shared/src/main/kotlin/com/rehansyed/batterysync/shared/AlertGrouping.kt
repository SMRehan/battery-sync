package com.rehansyed.batterysync.shared

/** One stored alert, as the Alerts screen needs it. */
data class AlertLine(val type: String, val title: String, val text: String, val timeMs: Long, val deviceId: String? = null)

/** Several identical alerts shown as one row: the newest one's time and text, and how many there were. */
data class AlertGroup(val type: String, val title: String, val text: String, val timeMs: Long, val count: Int, val deviceId: String? = null)

object AlertGrouping {
    /**
     * Collapses repeats (same type and title) into one row each. The row sits where the newest repeat is,
     * carries its time and text, and counts them. Result is newest first.
     */
    fun collapse(alerts: List<AlertLine>): List<AlertGroup> {
        val byKey = LinkedHashMap<Pair<String, String>, AlertGroup>()
        for (a in alerts.sortedByDescending { it.timeMs }) {
            val key = a.type to a.title
            val g = byKey[key]
            byKey[key] = if (g == null) AlertGroup(a.type, a.title, a.text, a.timeMs, 1, a.deviceId) else g.copy(count = g.count + 1)
        }
        return byKey.values.toList()
    }

    /** Total number of alerts behind [groups] (the "13 this week" figure). */
    fun total(groups: List<AlertGroup>): Int = groups.sumOf { it.count }
}
