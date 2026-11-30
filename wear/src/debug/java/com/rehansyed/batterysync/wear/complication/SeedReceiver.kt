package com.rehansyed.batterysync.wear.complication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.wear.WearState

/**
 * Debug only: seeds the phone reading and the glyph style so every complication state can be captured on an emulator with no phone.
 *
 *     adb shell am broadcast -a com.rehansyed.batterysync.debug.SEED -n com.rehansyed.batterysync/com.rehansyed.batterysync.wear.complication.SeedReceiver \
 *         --ei level 6 --es charge charging|full|discharging --es style a|b --ez connected true --ez stale false
 *
 * The watch's own state comes from the system battery (on an emulator: `adb shell dumpsys battery set level 6`).
 */
class SeedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val level = i.getIntExtra("level", 82)
        val charge = when (i.getStringExtra("charge")) {
            "charging" -> ChargeState.CHARGING
            "full" -> ChargeState.FULL
            else -> ChargeState.DISCHARGING
        }
        val stale = i.getBooleanExtra("stale", false)
        val now = System.currentTimeMillis()
        val phone = BatteryState(
            deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = level, chargeState = charge,
            connected = i.getBooleanExtra("connected", true), timestampMs = if (stale) now - 3 * 3_600_000L else now,
        )
        WearState.savePhone(c, Protocol.encode(phone))
        WearState.setDebugReach(c, !stale && i.getBooleanExtra("connected", true))
        i.getStringExtra("style")?.let { ComplicationStyle.set(c, GlyphStyle.of(it)) } ?: WearState.refreshComplications(c)
    }
}
