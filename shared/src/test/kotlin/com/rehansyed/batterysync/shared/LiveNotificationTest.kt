package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveNotificationTest {
    private val custom = NotificationPlan(customView = true, requestPromoted = false)
    private val live = NotificationPlan(customView = false, requestPromoted = true)

    @Test fun offNeverRequestsPromotion() {
        for (charging in listOf(false, true)) assertEquals(custom, LiveNotification.plan(LiveMode.OFF, charging, 36, true))
    }

    @Test fun chargingModePromotesOnlyWhileCharging() {
        assertEquals(live, LiveNotification.plan(LiveMode.CHARGING, true, 36, true))
        assertEquals(custom, LiveNotification.plan(LiveMode.CHARGING, false, 36, true))
    }

    @Test fun alwaysPromotesAllTheTime() {
        assertEquals(live, LiveNotification.plan(LiveMode.ALWAYS, false, 36, true))
        assertEquals(live, LiveNotification.plan(LiveMode.ALWAYS, true, 36, true))
    }

    @Test fun belowApi36OrDeniedKeepsTheCustomView() {
        for (mode in LiveMode.entries) for (charging in listOf(false, true)) {
            assertEquals(custom, LiveNotification.plan(mode, charging, 35, true))
            assertEquals(custom, LiveNotification.plan(mode, charging, 36, false))
        }
    }

    @Test fun parseFallsBackToTheDefault() {
        assertEquals(LiveMode.ALWAYS, LiveMode.parse("ALWAYS"))
        assertEquals(LiveMode.CHARGING, LiveMode.parse(null))
        assertEquals(LiveMode.CHARGING, LiveMode.parse("nope"))
    }
}
