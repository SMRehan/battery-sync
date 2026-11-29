package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.UpdateStatusMessage.Stage as Msg
import com.rehansyed.batterysync.shared.WatchSendFlow.Event
import com.rehansyed.batterysync.shared.WatchSendFlow.Stage
import com.rehansyed.batterysync.shared.UpdateBannerModel.Action
import com.rehansyed.batterysync.shared.UpdateBannerModel.Bar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchSendFlowTest {
    private val code = 1041L
    private fun start() = WatchSendFlow.start("0.1.6", code, 0)
    private fun WatchSendFlow.State.on(e: Event, now: Long = 0) = WatchSendFlow.reduce(this, e, now)
    private fun status(stage: Msg, c: Long = code, name: String? = null, reason: String? = null) =
        Event.Status(UpdateStatusMessage.of(stage, c, name, reason))

    @Test fun happyPath() {
        var s = start()
        assertEquals(Stage.DOWNLOADING, s.stage)
        s = s.on(Event.Downloading(40))
        assertEquals(40, s.percent)
        s = s.on(Event.Sending(0))
        assertEquals(Stage.SENDING, s.stage)
        s = s.on(Event.Sending(45))
        assertEquals(45, s.percent)
        s = s.on(Event.ChannelClosed)
        assertEquals(Stage.SENT, s.stage)
        s = s.on(status(Msg.RECEIVED))
        assertEquals(Stage.RECEIVED, s.stage)
        s = s.on(status(Msg.INSTALLING))
        assertEquals(Stage.INSTALLING, s.stage)
        s = s.on(status(Msg.INSTALLED, name = "0.1.6"))
        assertEquals(Stage.INSTALLED, s.stage)
        assertEquals("0.1.6", s.versionName)
        assertTrue(s.terminal)
    }

    @Test fun sendPercentIsMonotonic() {
        val s = start().on(Event.Sending(50)).on(Event.Sending(30)).on(Event.Sending(null))
        assertEquals(50, s.percent)
        assertEquals(Stage.SENDING, s.stage)
    }

    @Test fun failureAtEachStage() {
        listOf(
            start(),
            start().on(Event.Sending(10)),
            start().on(Event.ChannelClosed),
            start().on(status(Msg.RECEIVED)),
            start().on(status(Msg.INSTALLING)),
        ).forEach { s ->
            val f = s.on(status(Msg.FAILED, reason = "signature does not match"))
            assertEquals(Stage.FAILED, f.stage)
            assertEquals("signature does not match", f.reason)
            val g = s.on(Event.SendFailed("no connection"))
            assertEquals("no connection", g.reason)
        }
    }

    @Test fun failedWithoutReasonStillHasText() {
        assertEquals("unknown reason", start().on(status(Msg.FAILED)).reason)
    }

    @Test fun retryIsANewStart() {
        val failed = start().on(Event.SendFailed("x"))
        assertTrue(failed.terminal)
        val again = WatchSendFlow.start("0.1.6", code, 500)
        assertEquals(Stage.DOWNLOADING, again.stage)
        assertNull(again.reason)
    }

    @Test fun statusCanArriveBeforeTheChannelCloses() {
        val s = start().on(Event.Sending(99)).on(status(Msg.RECEIVED)).on(Event.ChannelClosed)
        assertEquals(Stage.RECEIVED, s.stage)
    }

    @Test fun outOfOrderStatusIsIgnored() {
        val s = start().on(status(Msg.INSTALLING)).on(status(Msg.RECEIVED))
        assertEquals(Stage.INSTALLING, s.stage)
    }

    @Test fun statusForAnotherVersionIsIgnored() {
        assertEquals(Stage.DOWNLOADING, start().on(status(Msg.INSTALLED, c = 999)).stage)
        assertEquals(Stage.INSTALLED, start().on(status(Msg.INSTALLED, c = 0)).stage)
    }

    @Test fun installedIsFinal() {
        val s = start().on(status(Msg.INSTALLED)).on(status(Msg.FAILED, reason = "x")).on(Event.Sending(5))
        assertEquals(Stage.INSTALLED, s.stage)
    }

    @Test fun watchVersionReachingTargetMeansInstalled() {
        assertEquals(Stage.INSTALLED, start().on(Event.ChannelClosed).on(Event.WatchVersion(1041)).stage)
        assertEquals(Stage.INSTALLED, start().on(Event.ChannelClosed).on(Event.WatchVersion(1050)).stage)
        assertEquals(Stage.SENT, start().on(Event.ChannelClosed).on(Event.WatchVersion(1020)).stage)
        assertEquals(Stage.SENT, start().on(Event.ChannelClosed).on(Event.WatchVersion(null)).stage)
    }

    @Test fun lateInstalledRecoversFromGiveUp() {
        val gone = start().on(Event.ChannelClosed, 0).on(Event.Tick, WatchSendFlow.GIVE_UP_AFTER_MS)
        assertEquals(Stage.FAILED, gone.stage)
        assertEquals(Stage.INSTALLED, gone.on(status(Msg.INSTALLED)).stage)
        assertEquals(Stage.FAILED, gone.on(status(Msg.RECEIVED)).stage)
    }

    // --- lost status message rule ---

    @Test fun silenceAfterSendShowsWaitingThenGivesUp() {
        var s = start().on(Event.ChannelClosed, 1_000)
        s = s.on(Event.Tick, 1_000 + WatchSendFlow.WAIT_AFTER_MS - 1)
        assertFalse(s.waiting)
        s = s.on(Event.Tick, 1_000 + WatchSendFlow.WAIT_AFTER_MS)
        assertTrue(s.waiting)
        assertEquals(Stage.SENT, s.stage)
        assertEquals("Waiting for the watch…", UpdateBannerModel.ofFlow(s)!!.text)
        s = s.on(Event.Tick, 1_000 + WatchSendFlow.GIVE_UP_AFTER_MS)
        assertEquals(Stage.FAILED, s.stage)
        assertEquals(WatchSendFlow.REASON_NO_ANSWER, s.reason)
        assertEquals(Action.RETRY, UpdateBannerModel.ofFlow(s)!!.action)
    }

    @Test fun aStatusResetsTheSilenceClock() {
        var s = start().on(Event.ChannelClosed, 0).on(Event.Tick, WatchSendFlow.WAIT_AFTER_MS)
        assertTrue(s.waiting)
        s = s.on(status(Msg.RECEIVED), 100_000)
        assertFalse(s.waiting)
        s = s.on(Event.Tick, 100_000 + WatchSendFlow.WAIT_AFTER_MS - 1)
        assertEquals(Stage.RECEIVED, s.stage)
        assertFalse(s.waiting)
    }

    @Test fun tickNeverTimesOutSendingOrDownloading() {
        val far = 10 * WatchSendFlow.GIVE_UP_AFTER_MS
        assertEquals(Stage.DOWNLOADING, start().on(Event.Tick, far).stage)
        assertEquals(Stage.SENDING, start().on(Event.Sending(5)).on(Event.Tick, far).stage)
    }

    // --- banner lines ---

    @Test fun bannerLines() {
        val sending = UpdateBannerModel.ofFlow(start().on(Event.Sending(45)))!!
        assertEquals("Sending to watch 45%", sending.text)
        assertEquals(Bar.DETERMINATE, sending.bar)
        assertEquals(45, sending.percent)
        assertEquals(Bar.INDETERMINATE, UpdateBannerModel.ofFlow(start().on(Event.Sending(null)))!!.bar)
        assertEquals("Sending to watch…", UpdateBannerModel.ofFlow(start().on(Event.Sending(null)))!!.text)
        val dl = UpdateBannerModel.ofFlow(start().on(Event.Downloading(40)))!!
        assertEquals("Downloading 40%", dl.text)
        assertEquals(Bar.DETERMINATE, dl.bar)
        val inst = UpdateBannerModel.ofFlow(start().on(status(Msg.INSTALLING)))!!
        assertEquals("Watch is installing…", inst.text)
        assertEquals(Bar.INDETERMINATE, inst.bar)
        val done = UpdateBannerModel.ofFlow(start().on(status(Msg.INSTALLED, name = "0.1.6")))!!
        assertEquals("Watch updated to 0.1.6", done.text)
        assertEquals(Bar.NONE, done.bar)
        val failed = UpdateBannerModel.ofFlow(start().on(status(Msg.FAILED, reason = "install not allowed")))!!
        assertEquals("Watch update failed: install not allowed", failed.text)
        assertEquals(Action.RETRY, failed.action)
        assertEquals("Retry", Action.RETRY.label)
        assertNull(UpdateBannerModel.ofFlow(null))
    }

    @Test fun phoneDownloadLineUsesTheDeterminateBar() {
        val model = UpdateActionsModel.of(true, true, 1041, 1041, true, true, true)
        val l = UpdateBannerModel.of("0.1.6", model, phoneWorking = true, progressPercent = 40, phoneDownloading = true)!!
        assertEquals("Downloading 40%", l.text)
        assertEquals(Bar.DETERMINATE, l.bar)
        val unknown = UpdateBannerModel.of("0.1.6", model, phoneWorking = true, phoneDownloading = true)!!
        assertEquals("Downloading…", unknown.text)
        assertEquals(Bar.INDETERMINATE, unknown.bar)
        // The install hand-over part keeps the old wording.
        assertEquals("Updating…", UpdateBannerModel.of("0.1.6", model, phoneWorking = true)!!.text)
    }
}
