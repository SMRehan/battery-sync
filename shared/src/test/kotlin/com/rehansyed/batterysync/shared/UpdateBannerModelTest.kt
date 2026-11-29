package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.UpdateBannerModel.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateBannerModelTest {
    private fun model(
        phoneBehind: Boolean = false,
        watchCode: Long? = 1041,
        watchReachable: Boolean = true,
        signingMatches: Boolean = true,
    ) = UpdateActionsModel.of(true, phoneBehind, 1041, watchCode, watchReachable, true, signingMatches)

    @Test fun phoneBehindOffersUpdate() {
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true))!!
        assertEquals("battery-sync 0.1.2 is out", l.text)
        assertEquals(Action.UPDATE_PHONE, l.action)
    }

    @Test fun phoneBehindWinsOverWatchBehind() {
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true, watchCode = 1040))!!
        assertEquals(Action.UPDATE_PHONE, l.action)
    }

    @Test fun phoneCurrentWatchBehindOffersSend() {
        val l = UpdateBannerModel.of("0.1.2", model(watchCode = 1040))!!
        assertEquals("battery-sync 0.1.2 is out for the watch", l.text)
        assertEquals(Action.SEND_TO_WATCH, l.action)
    }

    @Test fun bothCurrentShowsNoBanner() = assertNull(UpdateBannerModel.of("0.1.2", model()))

    @Test fun noReleaseShowsNoBanner() = assertNull(UpdateBannerModel.of("0.1.2", UpdateActionsModel.Model()))

    @Test fun phoneWorkingShowsProgressWithoutAction() {
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true), phoneWorking = true, progressPercent = 40)!!
        assertEquals("Updating… 40%", l.text)
        assertEquals(Action.NONE, l.action)
    }

    @Test fun workingWithoutKnownProgressHasNoPercent() {
        assertEquals("Updating…", UpdateBannerModel.of("0.1.2", model(phoneBehind = true), phoneWorking = true)!!.text)
    }

    @Test fun progressIsClamped() {
        assertEquals("Updating… 100%", UpdateBannerModel.of("0.1.2", model(phoneBehind = true), phoneWorking = true, progressPercent = 140)!!.text)
    }

    @Test fun watchWorkingShowsSending() {
        val l = UpdateBannerModel.of("0.1.2", model(watchCode = 1040), watchWorking = true, progressPercent = 10)!!
        assertEquals("Sending to watch… 10%", l.text)
        assertEquals(Action.NONE, l.action)
    }

    @Test fun phoneErrorGoesToDetails() {
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true), phoneStatus = "Update failed. Check the connection and try again, or use Download in browser.")!!
        assertEquals(Action.DETAILS, l.action)
        assertEquals("Phone update needs attention", l.text)
    }

    @Test fun watchErrorGoesToDetails() {
        val l = UpdateBannerModel.of("0.1.2", model(watchCode = 1040), watchStatus = "Couldn't send to the watch. Try again.")!!
        assertEquals(Action.DETAILS, l.action)
        assertEquals("Watch update needs attention", l.text)
    }

    @Test fun progressAndSuccessSentencesAreNotErrors() {
        assertFalse(UpdateBannerModel.isFailure(null))
        assertFalse(UpdateBannerModel.isFailure("Downloading the phone app…"))
        assertFalse(UpdateBannerModel.isFailure("Installing… Android may ask you to confirm."))
        assertFalse(UpdateBannerModel.isFailure("Sending to the watch…"))
        assertFalse(UpdateBannerModel.isFailure("Sent. The watch installs it now. If it asks, tap the notification on the watch."))
        assertTrue(UpdateBannerModel.isFailure("Download failed. Check the connection and try again."))
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true), phoneStatus = "Installing… Android may ask you to confirm.")!!
        assertEquals(Action.UPDATE_PHONE, l.action)
    }

    @Test fun signingMismatchGoesToDetails() {
        val l = UpdateBannerModel.of("0.1.2", model(phoneBehind = true, signingMatches = false))!!
        assertEquals("0.1.2 is out · can't update itself", l.text)
        assertEquals(Action.DETAILS, l.action)
    }

    @Test fun watchNotConnectedGoesToDetails() {
        val l = UpdateBannerModel.of("0.1.2", model(watchCode = 1040, watchReachable = false))!!
        assertEquals("0.1.2 is out · watch not connected", l.text)
        assertEquals(Action.DETAILS, l.action)
    }

    @Test fun staleWatchErrorIgnoredWhenWatchNoLongerBehind() {
        assertNull(UpdateBannerModel.of("0.1.2", model(), watchStatus = "Couldn't send to the watch. Try again."))
    }

    @Test fun actionLabels() {
        assertEquals("Update", Action.UPDATE_PHONE.label)
        assertEquals("Send to watch", Action.SEND_TO_WATCH.label)
        assertEquals("Details", Action.DETAILS.label)
        assertNull(Action.NONE.label)
    }
}
