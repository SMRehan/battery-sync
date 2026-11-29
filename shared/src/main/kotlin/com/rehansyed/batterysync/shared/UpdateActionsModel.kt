package com.rehansyed.batterysync.shared

/**
 * Which buttons and lines the update actions (the Devices card and the Settings row share them) show.
 * Pure so the two places never diverge.
 */
object UpdateActionsModel {
    const val WATCH_NOT_CONNECTED = "Watch not connected: open battery-sync on the watch to send the update"
    const val PHONE_SIGNING_MISMATCH =
        "This copy was installed outside GitHub releases and can't update itself. " +
            "Back up your data (Settings › Data, units and charts), then reinstall from the release page."
    const val WATCH_SIGNING_MISMATCH = "Installed from a different source. Reinstall from the release page."

    /** What to show. */
    data class Model(
        /** "Update phone" button. */
        val updatePhone: Boolean = false,
        /** The explanation, release page and data page buttons instead of "Update phone". */
        val signingMismatch: Boolean = false,
        /** "Send to watch" button. */
        val sendToWatch: Boolean = false,
        /** The "Watch not connected" line instead of the button. */
        val watchNotConnected: Boolean = false,
    ) {
        /** Anything to show at all; the card and row stay hidden otherwise. */
        val visible: Boolean get() = updatePhone || signingMismatch || sendToWatch || watchNotConnected
    }

    /**
     * @param releaseAvailable a release is known (there is something to compare with).
     * @param phoneBehind the release's phone build is newer than this one.
     * @param releaseWatchCode the release's watch version code, null when it has no watch app.
     * @param watchCode the watch's version code: as reported while connected, else the last one seen; null if never reported.
     * @param watchReachable a watch with battery-sync is connected right now.
     * @param watchPaired a watch has reported to this phone at least once (no watch, no watch lines).
     * @param signingMatches the phone's signature matches the release's (true until a download proves otherwise).
     */
    fun of(
        releaseAvailable: Boolean,
        phoneBehind: Boolean,
        releaseWatchCode: Long?,
        watchCode: Long?,
        watchReachable: Boolean,
        watchPaired: Boolean,
        signingMatches: Boolean,
    ): Model {
        if (!releaseAvailable) return Model()
        val watchBehind = releaseWatchCode != null && (watchCode == null || releaseWatchCode > watchCode)
        return Model(
            updatePhone = phoneBehind && signingMatches,
            signingMismatch = phoneBehind && !signingMatches,
            sendToWatch = watchBehind && watchReachable,
            watchNotConnected = watchBehind && !watchReachable && watchPaired,
        )
    }
}
