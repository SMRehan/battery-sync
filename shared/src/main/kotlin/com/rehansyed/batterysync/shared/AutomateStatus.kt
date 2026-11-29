package com.rehansyed.batterysync.shared

/** How the Automate privileged source is doing, derived from what the app last heard from the flow. */
enum class AutomateState { CONNECTED, CHECKING, PRIVILEGED_OFF, QUIET, WRONG_TOKEN, PERMISSION_MISSING, NOT_SET_UP }

/** The state plus the facts behind it, for the Data source card and the Settings row. */
data class AutomateStatus(
    val state: AutomateState,
    val lastDataMs: Long,
    val intervalS: Int,
    val privileged: Boolean,
    val grantMissing: Boolean,
    val lastError: String? = null,
) {
    companion object {
        /** How long a live check waits for a reply before it counts as "No reply". */
        const val CHECK_TIMEOUT_MS = 15_000L

        /**
         * Same rules as the Devices banner. Automate's inexact Delay can stretch to about 2x under Doze,
         * so "quiet" means no data for 3 x 2 x interval. [checkingSinceMs] is the time of a live check
         * request (0 = none); until a valid or wrong-token broadcast newer than it arrives, or the
         * timeout passes, the state is CHECKING.
         */
        fun of(
            lastValidMs: Long,
            lastMismatchMs: Long,
            intervalS: Int,
            privileged: Boolean,
            grantMissing: Boolean,
            nowMs: Long,
            checkingSinceMs: Long = 0,
            lastError: String? = null,
        ): AutomateStatus {
            val checking = checkingSinceMs > 0 && lastValidMs <= checkingSinceMs && lastMismatchMs <= checkingSinceMs &&
                nowMs - checkingSinceMs < CHECK_TIMEOUT_MS
            val state = when {
                checking -> AutomateState.CHECKING
                lastValidMs == 0L && lastMismatchMs == 0L -> AutomateState.NOT_SET_UP
                lastMismatchMs > lastValidMs -> AutomateState.WRONG_TOKEN
                nowMs - lastValidMs > 6L * intervalS * 1000 -> AutomateState.QUIET
                !privileged -> AutomateState.PRIVILEGED_OFF
                grantMissing -> AutomateState.PERMISSION_MISSING
                else -> AutomateState.CONNECTED
            }
            return AutomateStatus(state, lastValidMs, intervalS, privileged, grantMissing, lastError)
        }

        /**
         * "New token" asks first only while the connection works: replacing the token then stops the running flow.
         * In every other state the flow is not working anyway, so one tap is enough.
         */
        fun needsConfirm(state: AutomateState): Boolean = state == AutomateState.CONNECTED

        fun needsConfirm(status: AutomateStatus): Boolean = needsConfirm(status.state)

        fun headline(status: AutomateStatus): String = when (status.state) {
            AutomateState.CONNECTED -> "Connected"
            AutomateState.CHECKING -> "Checking…"
            AutomateState.PRIVILEGED_OFF -> "Privileged mode off"
            AutomateState.QUIET -> "No data from Automate"
            AutomateState.WRONG_TOKEN -> "Wrong token"
            AutomateState.PERMISSION_MISSING -> "Permission missing"
            AutomateState.NOT_SET_UP -> "Not set up"
        }

        /**
         * One detail line. [checkResult] (from [checkResult]) goes first when a live check has finished.
         * [clock] formats an epoch time as the local time of day.
         */
        fun detail(status: AutomateStatus, nowMs: Long, clock: (Long) -> String, checkResult: String? = null): String {
            val last = status.lastDataMs
            val parts = mutableListOf<String>()
            checkResult?.let { parts += it }
            when (status.state) {
                AutomateState.CONNECTED -> {
                    parts += "last data ${age(nowMs - last)}"
                    parts += "every ${interval(status.intervalS)}"
                    parts += if (status.privileged) "privileged" else "not privileged"
                    parts += if (status.grantMissing) "permission missing" else "permission granted"
                }
                AutomateState.CHECKING -> parts += "asking the flow for data"
                AutomateState.PRIVILEGED_OFF -> parts += "connect to your trusted Wi-Fi or start the flow again"
                AutomateState.QUIET -> parts += "check that the flow is still running"
                AutomateState.WRONG_TOKEN -> parts += "paste the token below into the flow again"
                AutomateState.PERMISSION_MISSING -> parts += "run the flow once, or grant it with Shizuku or adb"
                AutomateState.NOT_SET_UP -> parts += "paste the token below into the battery-info flow"
            }
            status.lastError?.let { parts += "last error: $it" }
            return parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
        }

        /**
         * How stale things are, for the wrong-token, privileged-off and quiet states: "Last good data 17:22 · every 15 min",
         * or "No good data yet" when nothing valid ever arrived. Null for the other states.
         */
        fun lastGoodLine(status: AutomateStatus, clock: (Long) -> String): String? = when (status.state) {
            AutomateState.WRONG_TOKEN, AutomateState.PRIVILEGED_OFF, AutomateState.QUIET ->
                if (status.lastDataMs > 0) "Last good data ${clock(status.lastDataMs)} · every ${interval(status.intervalS)}" else "No good data yet"
            else -> null
        }

        /** Outcome of a live check requested at [requestedAtMs], or null while it is still waiting (or none was made). */
        fun checkResult(requestedAtMs: Long, lastValidMs: Long, nowMs: Long): String? = when {
            requestedAtMs <= 0 -> null
            lastValidMs > requestedAtMs -> "Replied in ${maxOf(1L, (lastValidMs - requestedAtMs + 500) / 1000)} s"
            nowMs - requestedAtMs >= CHECK_TIMEOUT_MS -> "No reply"
            else -> null
        }

        /**
         * The four facts under the state strip: Last good data, Interval, Privileged mode, Permission.
         * "Last good data" is the clock time, with "(2 min ago)" while it is recent, or "None yet".
         */
        fun facts(status: AutomateStatus, nowMs: Long, clock: (Long) -> String): List<Pair<String, String>> = listOf(
            "Last good data" to if (status.lastDataMs > 0) clock(status.lastDataMs) + (if (nowMs - status.lastDataMs < 3_600_000L) " (${age(nowMs - status.lastDataMs)})" else "") else "None yet",
            "Interval" to "every ${interval(status.intervalS)}",
            "Privileged mode" to if (status.privileged) "on" else "off",
            "Permission" to if (status.grantMissing) "missing" else "granted",
        )

        /** Short line for the Settings Data source row. */
        fun settingsLine(status: AutomateStatus, nowMs: Long, clock: (Long) -> String): String = when (status.state) {
            AutomateState.CONNECTED -> "Automate connected · ${age(nowMs - status.lastDataMs)}"
            AutomateState.CHECKING -> "Automate checking…"
            AutomateState.PRIVILEGED_OFF -> "Automate: privileged mode off"
            AutomateState.QUIET -> "Automate quiet since ${clock(status.lastDataMs)}"
            AutomateState.WRONG_TOKEN -> "Automate: wrong token"
            AutomateState.PERMISSION_MISSING -> "Automate: permission missing"
            AutomateState.NOT_SET_UP -> "Automate not set up"
        }

        /** "just now", "2 min ago", "3 h ago", "2 d ago". */
        internal fun age(ageMs: Long): String {
            val minutes = maxOf(0L, ageMs) / 60_000
            return when {
                minutes < 1 -> "just now"
                minutes < 60 -> "$minutes min ago"
                minutes < 48 * 60 -> "${minutes / 60} h ago"
                else -> "${minutes / (24 * 60)} d ago"
            }
        }

        /** "15 min", "1 h", "90 s". */
        internal fun interval(intervalS: Int): String = when {
            intervalS < 120 -> "$intervalS s"
            intervalS % 3600 == 0 -> "${intervalS / 3600} h"
            else -> "${intervalS / 60} min"
        }
    }
}
