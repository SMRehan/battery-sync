package com.rehansyed.batterysync.monitor

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Android 16 force-groups a group child that has no summary together with the app's ungrouped notifications. The
 * ongoing notification therefore has its own group with a summary, while the alerts keep their summary-less group
 * and stay auto-grouped with the update notice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationGroupTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val nm: NotificationManager get() = ctx.getSystemService(NotificationManager::class.java)
    private val now = 1_700_000_000_000L

    private val phone = BatteryState(
        deviceId = "phone", name = "Test Phone 9", kind = DeviceKind.PHONE, level = 37, chargeState = ChargeState.CHARGING,
        currentMa = 462, timestampMs = now,
    )
    private val others = listOf(BatteryState(deviceId = "kb", name = "Clacky Keys K2", kind = DeviceKind.OTHER, level = 69, chargeState = ChargeState.DISCHARGING, timestampMs = now))

    private fun isSummary(n: Notification) = n.flags and Notification.FLAG_GROUP_SUMMARY != 0
    private fun active(id: Int) = nm.activeNotifications.filter { it.id == id }

    @Before fun channels() = Notifications.createChannels(ctx)

    @Test fun theOngoingNotificationIsAChildOfItsOwnGroup() {
        val n = Notifications.ongoing(ctx, phone, others, null, null, now)
        assertEquals(Notifications.GROUP_STATUS, n.group)
        assertFalse(isSummary(n))
        // The one-line "hidden" form stays in the same group.
        val hidden = Notifications.ongoing(ctx, phone, others, null, null, now, hiddenUntilMs = now + 3_600_000L)
        assertEquals(Notifications.GROUP_STATUS, hidden.group)
        assertNotEquals(Notifications.GROUP_STATUS, Notifications.GROUP_ALERTS)
    }

    @Test fun theStatusGroupHasASilentOngoingSummaryOnTheChildsChannel() {
        val s = Notifications.statusSummary(ctx, Notifications.CHANNEL_STATUS)
        assertEquals(Notifications.GROUP_STATUS, s.group)
        assertTrue(isSummary(s))
        assertTrue(s.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.GROUP_ALERT_CHILDREN, s.groupAlertBehavior)
        assertEquals(Notifications.CHANNEL_STATUS, s.channelId)
    }

    @Test fun theSummaryIsPostedWithTheOngoingNotificationAndFollowsItsChannel() {
        val n = Notifications.ongoing(ctx, phone, others, null, null, now)
        Notifications.ensureStatusSummary(ctx, n)
        val posted = active(Notifications.STATUS_SUMMARY_ID).single().notification
        assertEquals(n.group, posted.group)
        assertTrue(isSummary(posted))
        assertEquals(n.channelId, posted.channelId)
        // Hidden for 1 h: the child moves to the minimal channel and the summary follows, so both share a section.
        val hidden = Notifications.ongoing(ctx, phone, others, null, null, now, hiddenUntilMs = now + 3_600_000L)
        Notifications.ensureStatusSummary(ctx, hidden)
        assertEquals(Notifications.CHANNEL_STATUS_MIN, active(Notifications.STATUS_SUMMARY_ID).single().notification.channelId)
        Notifications.cancelStatusSummary(ctx)
        assertTrue(active(Notifications.STATUS_SUMMARY_ID).isEmpty())
    }

    @Test fun alertsKeepTheirOwnSummaryLessGroup() {
        Notifications.alert(ctx, 11, "12% left", "Charge soon", android.R.drawable.ic_dialog_alert)
        val alert = active(11).single().notification
        assertEquals(Notifications.GROUP_ALERTS, alert.group)
        assertFalse(isSummary(alert))
        // No summary is posted for the alerts: Android keeps grouping them with the app's other notices.
        assertTrue(nm.activeNotifications.none { it.notification.group == Notifications.GROUP_ALERTS && isSummary(it.notification) })
    }
}
