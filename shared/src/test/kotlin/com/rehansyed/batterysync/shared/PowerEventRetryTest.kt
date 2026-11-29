package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerEventRetryTest {
    @Test fun eventsMapToTheStateTheyAnnounce() {
        assertEquals(true, PowerEventRetry.expectedCharging("android.intent.action.ACTION_POWER_CONNECTED"))
        assertEquals(false, PowerEventRetry.expectedCharging("android.intent.action.ACTION_POWER_DISCONNECTED"))
        assertNull(PowerEventRetry.expectedCharging("android.intent.action.BATTERY_CHANGED"))
        assertNull(PowerEventRetry.expectedCharging(null))
    }

    @Test fun readsAgainWhileTheStateLagsTheEvent() {
        assertTrue(PowerEventRetry.shouldRetry(expectedCharging = true, actualCharging = false, attemptsDone = 1))
        assertTrue(PowerEventRetry.shouldRetry(expectedCharging = false, actualCharging = null, attemptsDone = 0))
    }

    @Test fun stopsWhenTheStateAgreesOrAttemptsRunOut() {
        assertFalse(PowerEventRetry.shouldRetry(expectedCharging = true, actualCharging = true, attemptsDone = 1))
        assertFalse(PowerEventRetry.shouldRetry(expectedCharging = true, actualCharging = false, attemptsDone = PowerEventRetry.MAX_ATTEMPTS))
    }
}
