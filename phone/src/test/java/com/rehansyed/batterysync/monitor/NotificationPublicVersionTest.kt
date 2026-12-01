package com.rehansyed.batterysync.monitor

import android.app.Notification
import android.content.Context
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.NotifLayout
import com.rehansyed.batterysync.shared.NotificationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * With "hide sensitive content" the lock screen and the always-on display show the ongoing notification's public
 * version: the phone's line and a count of the other devices, never a device name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotificationPublicVersionTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val now = 1_700_000_000_000L

    private val phone = BatteryState(
        deviceId = "phone", name = "Test Phone 9", kind = DeviceKind.PHONE, level = 37, chargeState = ChargeState.CHARGING,
        currentMa = 462, temperatureC = 30.2f, timestampMs = now,
    )

    private fun dev(id: String, name: String, kind: DeviceKind, level: Int) =
        BatteryState(deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = now)

    private val others = listOf(
        dev("mac", "Studio Desk Mac", DeviceKind.LAPTOP, 61),
        dev("kb", "Clacky Keys K2", DeviceKind.OTHER, 69),
        dev("watch", "Orbit Watch 5", DeviceKind.WATCH, 80),
    )
    private val names = others.map { it.name } + phone.name + listOf("Studio", "Clacky", "Orbit")

    private fun ongoing(p: BatteryState = phone) = Notifications.ongoing(ctx, p, others, null, null, now)

    /** Every value the public version carries, as text. */
    private fun allText(n: Notification): String = (n.extras.keySet().joinToString("\n") { "$it=${n.extras.get(it)}" } +
        "\n" + listOfNotNull(n.tickerText, n.extras.getCharSequence(Notification.EXTRA_TITLE), n.extras.getCharSequence(Notification.EXTRA_TEXT)).joinToString("\n")).replace('\u00A0', ' ')

    @Test fun theNotificationIsPrivateAndItsPublicVersionHasNoDeviceNames() {
        val n = ongoing()
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertNotNull(n.publicVersion)
        val pub = n.publicVersion!!
        assertEquals(Notification.VISIBILITY_PUBLIC, pub.visibility)
        val text = allText(pub)
        for (name in names) assertFalse("public version shows \"$name\": $text", text.contains(name))
        assertEquals("Charging · 37%", pub.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("+462 mA · +3 devices", pub.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test fun thePublicVersionMatchesTheNotificationsStateAndProgress() {
        for (p in listOf(phone, phone.copy(level = 82, chargeState = ChargeState.DISCHARGING, currentMa = -412), phone.copy(level = 100, chargeState = ChargeState.FULL))) {
            val n = ongoing(p)
            val pub = n.publicVersion!!
            assertEquals(n.channelId, pub.channelId)
            assertEquals(n.smallIcon.resId, pub.smallIcon.resId)
            assertEquals(n.category, pub.category)
            assertTrue(pub.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(100, pub.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
            assertEquals(p.level, pub.extras.getInt(Notification.EXTRA_PROGRESS))
            // The same model drives both: the public title is the phone's line for the same state.
            val m = Notifications.model(p, others, null, null, now, layout = NotifLayout.forFontScale(1f))
            assertEquals(Notifications.phoneLine(m, null).title, pub.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        }
    }

    @Test fun theLiveUpdateLineAndThePublicLineShareThePhonePart() {
        val m = Notifications.model(phone, others, null, null, now, layout = NotifLayout.forFontScale(1f))
        val full = Notifications.phoneLine(m, m.text)
        val public = Notifications.phoneLine(m, NotificationText.deviceCountText(m.rows))
        assertEquals(full.title, public.title)
        assertEquals("+462 mA · +3 devices", public.text)
        // The full line starts with the same phone part, then names the devices.
        assertTrue(full.text!!.startsWith("+462 mA · "))
        // Names are glued with no-break spaces in the head text.
        assertTrue(full.text!!.replace('\u00A0', ' ').contains("Studio Desk Mac"))
        // Not charging: the one-line title and the count.
        val off = Notifications.model(phone.copy(level = 82, chargeState = ChargeState.DISCHARGING, currentMa = -412), others, null, null, now, layout = NotifLayout.forFontScale(1f))
        assertEquals(off.minimizedTitle, Notifications.phoneLine(off, "+3 devices").title)
        assertEquals("+3 devices", Notifications.phoneLine(off, NotificationText.deviceCountText(off.rows)).text)
    }

    @Test fun beforeTheFirstReadingThePublicVersionSaysMonitoring() {
        val n = Notifications.ongoing(ctx, null, others, null, null, now)
        val pub = n.publicVersion!!
        assertEquals("Monitoring", pub.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        for (name in names) assertFalse(allText(pub).contains(name))
    }
}
