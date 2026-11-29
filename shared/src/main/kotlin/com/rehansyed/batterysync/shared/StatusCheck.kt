package com.rehansyed.batterysync.shared

/** What a failing row's button does; the phone maps each to an action. */
enum class CheckFix { NONE, START_RECORDING, ALLOW_NOTIFICATIONS, BATTERY_SETTINGS, ALLOW_NEARBY, USAGE_DISCLOSURE, DATA_SOURCE, INSTALL_WATCH }

/** One line of the Status check page. [needed] rows count toward "N things need attention"; optional rows never do. */
data class CheckRow(
    val id: String,
    val needed: Boolean,
    val ok: Boolean,
    val title: String,
    val sub: String,
    val fix: CheckFix = CheckFix.NONE,
    val fixLabel: String? = null,
)

/** Everything the checks read, gathered by the phone; pure so the wording and rules are tested. */
data class StatusInputs(
    val nowMs: Long,
    /** Time of the phone's newest stored reading; null if none. */
    val lastReadingMs: Long?,
    val notificationsAllowed: Boolean,
    val batteryUnrestricted: Boolean,
    val nearbyAllowed: Boolean,
    val usageAccess: Boolean,
    val automate: AutomateState?,
    val automateLastMs: Long,
    val watchName: String?,
    /** The watch app's latest report (a device row that carries an app version), null if never. */
    val watchReportMs: Long?,
    val watchReachable: Boolean,
)

object StatusCheck {
    /** A reading newer than this counts as "recording is running". */
    const val READING_FRESH_MS = 10 * 60_000L

    /** How recent the watch app's last report must be when the watch is not reachable right now. */
    const val WATCH_FRESH_MS = 6 * 3_600_000L

    fun rows(i: StatusInputs, clock: (Long) -> String): List<CheckRow> = listOf(
        reading(i), notifications(i), battery(i), nearby(i), usage(i), automate(i, clock), watch(i, clock),
    )

    private fun reading(i: StatusInputs): CheckRow {
        val last = i.lastReadingMs
        return if (last != null && i.nowMs - last <= READING_FRESH_MS) {
            CheckRow("reading", true, true, "Last reading ${AutomateStatus.age(i.nowMs - last)}", "Own recording is running")
        } else {
            val title = if (last == null) "No reading yet" else "Last reading ${AutomateStatus.age(i.nowMs - last)}"
            CheckRow("reading", true, false, title, "Recording looks stopped", CheckFix.START_RECORDING, "Start recording")
        }
    }

    private fun notifications(i: StatusInputs) = if (i.notificationsAllowed) {
        CheckRow("notifications", true, true, "Notifications allowed", "The ongoing notification keeps recording alive")
    } else {
        CheckRow("notifications", true, false, "Notifications are off", "Android may stop recording without the ongoing notification",
            CheckFix.ALLOW_NOTIFICATIONS, "Allow notifications")
    }

    private fun battery(i: StatusInputs) = if (i.batteryUnrestricted) {
        CheckRow("battery", true, true, "Battery use: unrestricted", "Android won't pause battery-sync in the background")
    } else {
        CheckRow("battery", true, false, "Battery use is optimised", "Android can pause recording in the background", CheckFix.BATTERY_SETTINGS, "Open battery settings")
    }

    private fun nearby(i: StatusInputs) = if (i.nearbyAllowed) {
        CheckRow("nearby", true, true, "Nearby devices allowed", "Needed for Bluetooth levels")
    } else {
        CheckRow("nearby", true, false, "Nearby devices not allowed", "Needed for Bluetooth levels", CheckFix.ALLOW_NEARBY, "Allow nearby devices")
    }

    private fun usage(i: StatusInputs) = if (i.usageAccess) {
        CheckRow("usage", false, true, "Usage access on", "For the Apps tab")
    } else {
        CheckRow("usage", false, false, "Usage access off", "Optional: battery use by app in the Apps tab", CheckFix.USAGE_DISCLOSURE, "Turn on")
    }

    private fun automate(i: StatusInputs, clock: (Long) -> String): CheckRow {
        val optional = "Optional: kernel capacity and per-bud levels"
        return when (i.automate) {
            AutomateState.CONNECTED, AutomateState.CHECKING ->
                CheckRow("automate", false, true, "Automate connected", "Last report ${clock(i.automateLastMs)}")
            null, AutomateState.NOT_SET_UP ->
                CheckRow("automate", false, false, "Automate not set up", optional, CheckFix.DATA_SOURCE, "Set up")
            AutomateState.WRONG_TOKEN ->
                CheckRow("automate", false, false, "Automate: wrong token", "Paste the token into the flow again", CheckFix.DATA_SOURCE, "Open data source")
            AutomateState.PRIVILEGED_OFF ->
                CheckRow("automate", false, false, "Automate: privileged mode off", "Last report ${clock(i.automateLastMs)}", CheckFix.DATA_SOURCE, "Open data source")
            AutomateState.QUIET ->
                CheckRow("automate", false, false, "No data from Automate", "Last report ${clock(i.automateLastMs)}", CheckFix.DATA_SOURCE, "Open data source")
            AutomateState.PERMISSION_MISSING ->
                CheckRow("automate", false, false, "Automate: permission missing", "Run the flow once, or grant it with Shizuku or adb", CheckFix.DATA_SOURCE, "Open data source")
        }
    }

    private fun watch(i: StatusInputs, clock: (Long) -> String): CheckRow {
        val report = i.watchReportMs
        val recent = report != null && i.nowMs - report <= WATCH_FRESH_MS
        return if (i.watchReachable || recent) {
            val name = i.watchName ?: "Watch"
            val sub = if (report != null) "$name · last sync ${clock(report)}" else name
            CheckRow("watch", false, true, "Watch app connected", sub)
        } else {
            CheckRow("watch", false, false, "Watch app not found", "Optional: your phone's battery on the watch face and tile", CheckFix.INSTALL_WATCH, "How to install")
        }
    }

    /**
     * The failing count the Devices banner and the Settings row show: the live evaluation once there is
     * one (so a pass clears an old failure at once), the stored count only while it is still running.
     */
    fun shownCount(live: Int?, stored: Int): Int = live ?: stored

    /** Needed rows that fail. */
    fun failing(rows: List<CheckRow>): Int = rows.count { it.needed && !it.ok }

    fun headline(failing: Int): String = when (failing) {
        0 -> "Everything needed is working"
        1 -> "1 thing needs attention"
        else -> "$failing things need attention"
    }

    fun subline(failing: Int, checkedAt: String): String = if (failing == 0) {
        "Checked $checkedAt. battery-sync re-checks every hour and tells you if something changes."
    } else {
        "Recording can stop or leave gaps until these are fixed."
    }

    /** Settings row subtitle; null until the first check. */
    fun settingsLine(failing: Int): String? = when {
        failing < 0 -> null
        failing == 0 -> "All good"
        failing == 1 -> "1 needs attention"
        else -> "$failing need attention"
    }

    /** Devices banner text. */
    fun bannerText(failing: Int): String =
        if (failing == 1) "Recording may stop: 1 thing needs attention." else "Recording may stop: $failing things need attention."
}
