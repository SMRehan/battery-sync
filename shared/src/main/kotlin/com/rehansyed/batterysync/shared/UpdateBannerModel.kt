package com.rehansyed.batterysync.shared

/**
 * The one line the Devices tab shows for an available update: text plus at most one action. Everything
 * else (notes, release page, browser download, watch row, signing and connection messages) lives in the
 * sheet the banner opens. Pure, built from the same inputs the old card used ([UpdateActionsModel.Model]).
 */
object UpdateBannerModel {
    /** What the banner's action does; [label] is its text, null for [NONE]. */
    enum class Action(val label: String?) {
        UPDATE_PHONE("Update"),
        SEND_TO_WATCH("Send to watch"),
        /** Opens the sheet. */
        DETAILS("Details"),
        /** Runs the send to the watch again after a failure. */
        RETRY("Retry"),
        NONE(null),
    }

    /** The thin bar along the banner's bottom edge. */
    enum class Bar { NONE, DETERMINATE, INDETERMINATE }

    /** The banner: [text] on one line, its [action], and the progress [bar] ([percent] is set for DETERMINATE). */
    data class Line(val text: String, val action: Action, val bar: Bar = Bar.NONE, val percent: Int? = null)

    private fun working(text: String, percent: Int?) =
        Line(if (percent != null) "$text $percent%" else "$text…", Action.NONE, if (percent != null) Bar.DETERMINATE else Bar.INDETERMINATE, percent)

    /**
     * The banner line for a "Send to watch" in progress or just finished ([WatchSendFlow]), or null when none
     * runs. Unlike [of] it needs no release: "Watch updated to X" shows even after the watch stops being behind.
     */
    fun ofFlow(s: WatchSendFlow.State?): Line? {
        s ?: return null
        return when (s.stage) {
            WatchSendFlow.Stage.DOWNLOADING -> working("Downloading", s.percent?.coerceIn(0, 100))
            WatchSendFlow.Stage.SENDING -> working("Sending to watch", s.percent?.coerceIn(0, 100))
            WatchSendFlow.Stage.SENT, WatchSendFlow.Stage.RECEIVED, WatchSendFlow.Stage.INSTALLING ->
                if (s.waiting) Line("Waiting for the watch…", Action.NONE, Bar.INDETERMINATE)
                else Line(when (s.stage) {
                    WatchSendFlow.Stage.SENT -> "Sent to watch…"
                    WatchSendFlow.Stage.RECEIVED -> "Watch received it…"
                    else -> "Watch is installing…"
                }, Action.NONE, Bar.INDETERMINATE)
            WatchSendFlow.Stage.INSTALLED -> Line("Watch updated to ${s.versionName}", Action.NONE)
            WatchSendFlow.Stage.FAILED -> Line("Watch update failed: ${s.reason ?: "unknown reason"}", Action.RETRY)
        }
    }

    private val progressPrefixes = listOf("Downloading", "Sending to", "Installing", "Sent.")

    /**
     * True when a status sentence from the phone or watch update is a failure or a prompt
     * that needs the sheet, false for null and for the in-progress and success sentences.
     */
    fun isFailure(status: String?): Boolean = status != null && progressPrefixes.none { status.startsWith(it) }

    /**
     * @param versionName the release's version, e.g. "0.1.2".
     * @param model which phone and watch actions apply ([UpdateActionsModel.of]).
     * @param phoneWorking the phone update is downloading or handing over to the installer.
     * @param watchWorking the watch update is downloading or being sent.
     * @param progressPercent download progress 0..100 while one is running, null when unknown.
     * @param phoneStatus the last phone update sentence, null if none.
     * @param watchStatus the last send-to-watch sentence, null if none.
     * @param phoneDownloading the phone update is in its download part ("Downloading 40%" instead of "Updating…").
     * @return null when there is nothing to show (everything current).
     */
    fun of(
        versionName: String,
        model: UpdateActionsModel.Model,
        phoneWorking: Boolean = false,
        watchWorking: Boolean = false,
        progressPercent: Int? = null,
        phoneStatus: String? = null,
        watchStatus: String? = null,
        phoneDownloading: Boolean = false,
    ): Line? {
        val p = progressPercent?.coerceIn(0, 100)
        val pct = p?.let { " $it%" }.orEmpty()
        val bar = if (p != null) Bar.DETERMINATE else Bar.INDETERMINATE
        if (phoneWorking && phoneDownloading) return working("Downloading", p)
        if (phoneWorking) return Line("Updating…$pct", Action.NONE, bar, p)
        if (watchWorking) return Line("Sending to watch…$pct", Action.NONE, bar, p)
        if (!model.visible) return null
        if (isFailure(phoneStatus) && (model.updatePhone || model.signingMismatch)) return Line("Phone update needs attention", Action.DETAILS)
        if (isFailure(watchStatus) && model.sendToWatch) return Line("Watch update needs attention", Action.DETAILS)
        val out = "battery-sync $versionName is out"
        return when {
            model.signingMismatch -> Line("$versionName is out · can't update itself", Action.DETAILS)
            model.updatePhone -> Line(out, Action.UPDATE_PHONE)
            model.sendToWatch -> Line("$out for the watch", Action.SEND_TO_WATCH)
            else -> Line("$versionName is out · watch not connected", Action.DETAILS)
        }
    }
}
