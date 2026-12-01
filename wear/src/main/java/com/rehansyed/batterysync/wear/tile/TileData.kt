package com.rehansyed.batterysync.wear.tile

import android.content.Context
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.wear.WearState
import com.rehansyed.batterysync.wear.complication.tileColor
import com.rehansyed.batterysync.wear.complication.tileIconRes
import com.rehansyed.batterysync.wear.complication.withReach
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One device as the tiles draw it: a ring, a state icon, "82%" and a type (or an age when it is old). */
internal data class TileCell(
    val level: Int,
    val color: Int,
    val iconRes: Int,
    val label: String,
    val description: String,
)

/** What the tiles show, read once per tile request. */
internal data class TileSnapshot(
    val phone: BatteryState?,
    val watch: BatteryState?,
    val accessories: List<BatteryState>,
    val phoneAway: Boolean,
    val now: Long,
) {
    /** "19:24", or "Phone not connected · 18:10" while the phone is away. */
    fun subline(): String? {
        val p = phone
        return when {
            p == null -> if (phoneAway) "Phone not connected" else "Waiting for the phone"
            phoneAway -> "Phone not connected · ${clock(p.timestampMs)}"
            else -> clock(p.timestampMs)
        }
    }

    /** Phone, watch, then the two lowest accessories. */
    fun cells(): List<TileCell> = buildList {
        add(phone?.let { cell(it, "Phone") } ?: TileCell(0, WEAR_STALE, com.rehansyed.batterysync.wear.R.drawable.ic_bs_phoneoff, "Phone", "Phone, no reading yet"))
        watch?.let { add(cell(it, "Watch")) }
        accessories.take(2).forEach { add(cell(it, typeLabel(it.kind))) }
    }

    private fun cell(s: BatteryState, type: String): TileCell {
        val label = if (DisplayRules.isStale(s, now)) DisplayRules.shortAge(DisplayRules.ageMs(s, now)) else type
        val desc = buildString {
            append("${s.name} ${s.level}%")
            append(com.rehansyed.batterysync.shared.ChargeDisplay.spoken(com.rehansyed.batterysync.shared.ChargeDisplay.of(s, now)))
            if (DisplayRules.isStale(s, now)) append(", not connected, ${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago")
        }
        return TileCell(s.level, tileColor(s, now), tileIconRes(s, now), label, desc)
    }

    companion object {
        const val WEAR_STALE = 0xFF909284.toInt()

        private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")

        fun clock(ms: Long): String = clockFormat.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

        fun typeLabel(k: DeviceKind): String = when (k) {
            DeviceKind.PHONE -> "Phone"
            DeviceKind.WATCH -> "Watch"
            DeviceKind.EARBUDS -> "Buds"
            DeviceKind.HEADPHONES -> "Headphones"
            DeviceKind.SPEAKER -> "Speaker"
            DeviceKind.CAR -> "Car"
            DeviceKind.CONTROLLER -> "Controller"
            DeviceKind.STYLUS -> "Stylus"
            DeviceKind.OTHER -> "Device"
            DeviceKind.LAPTOP -> "Laptop"
            DeviceKind.KEYBOARD -> "Keyboard"
            DeviceKind.MOUSE -> "Mouse"
        }

        /** Reads the cached phone data, the watch battery and reachability. */
        suspend fun read(c: Context): TileSnapshot {
            val now = System.currentTimeMillis()
            val reachable = WearState.phoneReachable(c)
            val phone = WearState.phone(c)?.withReach(reachable)
            val accessories = WearState.devices(c)
                .filter { it.kind != DeviceKind.PHONE && it.kind != DeviceKind.WATCH }
                .map { it.withReach(reachable) }
            return TileSnapshot(
                phone = phone,
                watch = WearState.watchState(c),
                accessories = DisplayRules.order(accessories, now),
                phoneAway = !reachable || (phone != null && DisplayRules.isStale(phone, now)),
                now = now,
            )
        }
    }
}
