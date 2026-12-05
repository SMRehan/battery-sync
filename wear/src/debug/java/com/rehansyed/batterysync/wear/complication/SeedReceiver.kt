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
 * `--es devices levels` seeds six states at the relayed and the direct (`watchbt:`) level (the colour sheet).
 * `--es devices icons` also seeds the phone's device list with picked icons (a doorbell, a mouse, a low controller), as the phone sends it:
 * the watch app's list, the Batteries tile and the ring then draw them. `--es devices none` clears it.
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
        when (i.getStringExtra("devices")) {
            "icons" -> {
                fun dev(id: String, name: String, kind: DeviceKind, level: Int, icon: String?, charge: ChargeState = ChargeState.DISCHARGING) = BatteryState(
                    deviceId = id, name = name, kind = kind, level = level, chargeState = charge, connected = true, timestampMs = now, icon = icon,
                )
                WearState.saveDevices(
                    c,
                    Protocol.encodeDevices(
                        listOf(
                            dev("00:00:5E:00:53:0D", "Front door", DeviceKind.OTHER, 52, "doorbell"),
                            dev("00:00:5E:00:53:AC", "MX Master 3", DeviceKind.OTHER, 71, "mouse"),
                            dev("00:00:5E:00:53:02", "Wireless controller", DeviceKind.CONTROLLER, 12, null),
                        ),
                    ),
                )
            }
            "levels" -> {
                // The six states at the two device levels on the watch: devices the phone reports (relayed) and the watch's own Bluetooth ones (`watchbt:`, direct).
                fun dev(id: String, name: String, level: Int, charge: ChargeState = ChargeState.DISCHARGING, connected: Boolean = true, ageMin: Long = 0) = BatteryState(
                    deviceId = id, name = name, kind = DeviceKind.HEADPHONES, level = level, chargeState = charge, connected = connected,
                    timestampMs = now - ageMin * 60_000,
                )
                val list = buildList {
                    for ((id, label) in listOf("00:00:5E:00:53:1" to "Relayed", "watchbt:00:00:5E:00:53:2" to "Direct")) {
                        add(dev("${id}1", "$label normal", 58)); add(dev("${id}2", "$label critical", 8))
                        add(dev("${id}3", "$label charging", 62, ChargeState.CHARGING)); add(dev("${id}4", "$label plugged in", 71, ChargeState.NOT_CHARGING)); add(dev("${id}7", "$label plugged 9%", 9, ChargeState.NOT_CHARGING))
                        add(dev("${id}5", "$label full", 100, ChargeState.FULL)); add(dev("${id}6", "$label not connected", 47, connected = false, ageMin = 180))
                    }
                }
                WearState.saveDevices(c, Protocol.encodeDevices(list))
            }
            "none" -> WearState.saveDevices(c, Protocol.encodeDevices(emptyList()))
        }
        WearState.setDebugReach(c, !stale && i.getBooleanExtra("connected", true))
        i.getStringExtra("variant")?.let { TestVariantComplicationService.setVariant(c, it.uppercase()) }
        androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
            .create(c, android.content.ComponentName(c, TestVariantComplicationService::class.java)).requestUpdateAll()
        i.getStringExtra("style")?.let { ComplicationStyle.set(c, GlyphStyle.of(it)) } ?: WearState.refreshComplications(c)
    }
}
