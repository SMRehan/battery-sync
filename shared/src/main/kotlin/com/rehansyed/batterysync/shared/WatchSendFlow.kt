package com.rehansyed.batterysync.shared

/**
 * State machine behind the banner for "Send to watch": DOWNLOADING -> SENDING -> SENT (channel closed) ->
 * RECEIVED -> INSTALLING -> INSTALLED, failing from any stage. Fed by the phone's own progress, the watch's
 * [UpdateStatusMessage]s, the watch version the phone reads, and a clock tick so a lost status message
 * never leaves the banner hanging: after [WAIT_AFTER_MS] of silence it says "Waiting for the watch…", after
 * [GIVE_UP_AFTER_MS] it fails with a Retry. Pure; the clock is passed in.
 */
object WatchSendFlow {
    const val WAIT_AFTER_MS = 90_000L
    const val GIVE_UP_AFTER_MS = 240_000L

    /** How long "Watch updated to X" stays before the banner clears. */
    const val DONE_SHOW_MS = 5_000L

    const val REASON_NO_ANSWER = "the watch did not answer"

    enum class Stage { DOWNLOADING, SENDING, SENT, RECEIVED, INSTALLING, INSTALLED, FAILED }

    data class State(
        val stage: Stage,
        val versionName: String,
        val targetCode: Long,
        /** Percent for DOWNLOADING and SENDING; null = unknown (indeterminate). */
        val percent: Int? = null,
        val reason: String? = null,
        /** True when no status came for [WAIT_AFTER_MS] after the file was sent. */
        val waiting: Boolean = false,
        val lastEventMs: Long = 0,
    ) {
        val terminal: Boolean get() = stage == Stage.INSTALLED || stage == Stage.FAILED
    }

    sealed interface Event {
        data class Downloading(val percent: Int?) : Event
        data class Sending(val percent: Int?) : Event
        /** The channel closed normally: every byte was handed over. */
        data object ChannelClosed : Event
        data class Status(val message: UpdateStatusMessage) : Event
        data class SendFailed(val reason: String) : Event
        /** The version code the phone now reads from the connected watch. */
        data class WatchVersion(val code: Long?) : Event
        data object Tick : Event
    }

    fun start(versionName: String, targetCode: Long, nowMs: Long) =
        State(Stage.DOWNLOADING, versionName, targetCode, lastEventMs = nowMs)

    private fun rank(s: Stage) = s.ordinal

    fun reduce(s: State, e: Event, nowMs: Long): State {
        if (s.stage == Stage.INSTALLED) return s
        if (e is Event.WatchVersion) {
            return if (e.code != null && e.code >= s.targetCode) s.copy(stage = Stage.INSTALLED, percent = null, reason = null, waiting = false, lastEventMs = nowMs) else s
        }
        if (s.stage == Stage.FAILED) {
            // A late "installed" still wins over a give-up.
            val m = (e as? Event.Status)?.message
            return if (m != null && m.parsedStage == UpdateStatusMessage.Stage.INSTALLED && matches(s, m))
                s.copy(stage = Stage.INSTALLED, versionName = m.name ?: s.versionName, percent = null, reason = null, waiting = false, lastEventMs = nowMs)
            else s
        }
        return when (e) {
            is Event.Downloading -> if (s.stage == Stage.DOWNLOADING) s.copy(percent = merge(s.percent, e.percent), lastEventMs = nowMs) else s
            is Event.Sending -> when {
                rank(s.stage) > rank(Stage.SENDING) -> s
                s.stage == Stage.SENDING -> s.copy(percent = merge(s.percent, e.percent), lastEventMs = nowMs)
                else -> s.copy(stage = Stage.SENDING, percent = e.percent, lastEventMs = nowMs)
            }
            Event.ChannelClosed -> if (rank(s.stage) < rank(Stage.SENT)) s.copy(stage = Stage.SENT, percent = null, waiting = false, lastEventMs = nowMs) else s
            is Event.Status -> status(s, e.message, nowMs)
            is Event.SendFailed -> s.copy(stage = Stage.FAILED, percent = null, reason = e.reason, waiting = false, lastEventMs = nowMs)
            Event.Tick -> tick(s, nowMs)
            is Event.WatchVersion -> s
        }
    }

    private fun merge(old: Int?, new: Int?): Int? = if (old == null) new else if (new == null) old else maxOf(old, new)

    private fun matches(s: State, m: UpdateStatusMessage) = m.code == 0L || m.code == s.targetCode

    private fun status(s: State, m: UpdateStatusMessage, nowMs: Long): State {
        if (!matches(s, m)) return s
        val to = when (m.parsedStage) {
            UpdateStatusMessage.Stage.FAILED -> return s.copy(stage = Stage.FAILED, percent = null, reason = m.reason?.ifBlank { null } ?: "unknown reason", waiting = false, lastEventMs = nowMs)
            UpdateStatusMessage.Stage.RECEIVED -> Stage.RECEIVED
            UpdateStatusMessage.Stage.INSTALLING -> Stage.INSTALLING
            UpdateStatusMessage.Stage.INSTALLED -> Stage.INSTALLED
            null -> return s
        }
        if (rank(to) < rank(s.stage)) return s // out of order: an older message arrived late
        return s.copy(stage = to, versionName = m.name ?: s.versionName, percent = null, waiting = false, lastEventMs = nowMs)
    }

    private fun tick(s: State, nowMs: Long): State {
        if (s.stage != Stage.SENT && s.stage != Stage.RECEIVED && s.stage != Stage.INSTALLING) return s
        val silence = nowMs - s.lastEventMs
        return when {
            silence >= GIVE_UP_AFTER_MS -> s.copy(stage = Stage.FAILED, reason = REASON_NO_ANSWER, waiting = false)
            silence >= WAIT_AFTER_MS -> if (s.waiting) s else s.copy(waiting = true)
            else -> s
        }
    }
}
