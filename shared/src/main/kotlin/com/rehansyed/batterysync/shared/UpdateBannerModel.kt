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
        NONE(null),
    }

    /** The banner: [text] on one line and its [action]. */
    data class Line(val text: String, val action: Action)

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
    ): Line? {
        val pct = progressPercent?.coerceIn(0, 100)?.let { " $it%" }.orEmpty()
        if (phoneWorking) return Line("Updating…$pct", Action.NONE)
        if (watchWorking) return Line("Sending to watch…$pct", Action.NONE)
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
