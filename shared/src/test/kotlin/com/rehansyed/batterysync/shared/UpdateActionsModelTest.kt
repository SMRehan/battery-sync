package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateActionsModelTest {
    private fun of(
        releaseAvailable: Boolean = true,
        phoneBehind: Boolean = false,
        releaseWatchCode: Long? = 1041,
        watchCode: Long? = 1040,
        watchReachable: Boolean = true,
        watchPaired: Boolean = true,
        signingMatches: Boolean = true,
    ) = UpdateActionsModel.of(releaseAvailable, phoneBehind, releaseWatchCode, watchCode, watchReachable, watchPaired, signingMatches)

    @Test fun noReleaseShowsNothing() = assertFalse(of(releaseAvailable = false, phoneBehind = true).visible)

    @Test fun phoneBehindShowsUpdatePhone() {
        val m = of(phoneBehind = true, watchCode = 1041)
        assertTrue(m.updatePhone)
        assertFalse(m.signingMismatch || m.sendToWatch || m.watchNotConnected)
    }

    @Test fun mismatchReplacesUpdatePhone() {
        val m = of(phoneBehind = true, signingMatches = false, watchCode = 1041)
        assertTrue(m.signingMismatch)
        assertFalse(m.updatePhone)
    }

    @Test fun mismatchNeedsAPhoneUpdate() = assertFalse(of(phoneBehind = false, signingMatches = false, watchCode = 1041).visible)

    @Test fun watchBehindAndReachableShowsSend() {
        val m = of()
        assertTrue(m.sendToWatch)
        assertFalse(m.watchNotConnected)
    }

    @Test fun watchBehindAndAwayShowsTheLineNotTheButton() {
        val m = of(watchReachable = false)
        assertTrue(m.watchNotConnected)
        assertFalse(m.sendToWatch)
        assertTrue(m.visible)
    }

    @Test fun unknownWatchVersionCountsAsBehind() {
        assertTrue(of(watchCode = null).sendToWatch)
        assertTrue(of(watchCode = null, watchReachable = false).watchNotConnected)
    }

    @Test fun currentWatchShowsNoWatchRow() {
        assertFalse(of(watchCode = 1041).visible)
        assertFalse(of(watchCode = 1042, watchReachable = false).visible)
    }

    @Test fun noWatchEverSeenShowsNoLine() = assertFalse(of(watchReachable = false, watchPaired = false).visible)

    @Test fun releaseWithoutWatchAppShowsNoWatchRow() = assertFalse(of(releaseWatchCode = null).visible)

    @Test fun textsAreTheAgreedOnes() {
        assertEquals("Watch not connected: open battery-sync on the watch to send the update", UpdateActionsModel.WATCH_NOT_CONNECTED)
        assertEquals("Installed from a different source. Reinstall from the release page.", UpdateActionsModel.WATCH_SIGNING_MISMATCH)
    }
}
