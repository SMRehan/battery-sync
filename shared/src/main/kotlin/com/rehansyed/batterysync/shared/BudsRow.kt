package com.rehansyed.batterysync.shared

/** One of the three boxes of the earbuds row on the Devices list. */
data class BudsBox(
    val part: BudPart,
    val label: String,
    /** Current level, or null when the part is not seen. */
    val level: Int?,
    /** Charging flag, only ever true while [level] is known and the reading is live. */
    val charging: Boolean,
    /** The box fills with the charging stripes ([BudsPartFill]): charging, live and below 100 %. */
    val stripes: Boolean,
    val low: Boolean,
    val family: DisplayRules.Family,
    /** "64%" for a seen part, "not seen · 2h" (or "not seen") for a missing one. */
    val valueText: String,
    /** Spoken form of this box: "Left, 64%" / "Right, not seen · 2h". */
    val description: String,
    /** The part is charging and full (100 %): flat fill with the bolt, worded "Full · on charger" ([ChargeDisplay]). */
    val full: Boolean = false,
)

/** The earbuds row: boxes in physical order (Left, Case, Right) and one content description. */
data class BudsRowModel(val name: String, val boxes: List<BudsBox>, val contentDescription: String)

/** Pure part of the BudsRow component (HANDOVER §3). */
object BudsRow {
    /** Physical order, the same in right-to-left layouts. */
    val ORDER = listOf(BudPart.LEFT, BudPart.CASE, BudPart.RIGHT)

    /** "2 h ago", "5 min ago", "3 d ago"; "just now" under a minute. */
    fun ago(ageMs: Long): String {
        val minutes = maxOf(0L, ageMs) / 60_000
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / (24 * 60)} d ago"
        }
    }

    /** "not seen · 6h" (the part's age as [DisplayRules.shortAge]), or just "not seen" when it was never seen. */
    fun notSeenText(s: BatteryState, part: BudPart, nowMs: Long): String =
        BudsText.seenMs(s, part)?.let { "not seen · ${DisplayRules.shortAge(maxOf(0L, nowMs - it))}" } ?: "not seen"

    /** Whether the row has anything to show per part; otherwise the device is drawn as a plain pill. */
    fun hasPartData(s: BatteryState): Boolean =
        BudPart.entries.any { BudsText.level(s, it) != null || BudsText.lastLevel(s, it) != null }

    fun model(s: BatteryState, nowMs: Long): BudsRowModel {
        val live = !DisplayRules.isStale(s, nowMs)
        val boxes = ORDER.map { part ->
            val level = BudsText.level(s, part)
            val flag = when (part) { BudPart.LEFT -> s.leftCharging; BudPart.RIGHT -> s.rightCharging; BudPart.CASE -> s.caseCharging }
            val charging = level != null && flag == true && live
            val family = when {
                level == null || !live -> DisplayRules.Family.STALE
                level <= DisplayRules.DEFAULT_LOW_LEVEL && !charging -> DisplayRules.Family.LOW
                else -> DisplayRules.Family.of(ConnectionLevel.of(s))
            }
            val value = level?.let { "$it%" } ?: notSeenText(s, part, nowMs)
            val kind = BudsPartFill.display(level, flag, live)
            BudsBox(
                part, part.label, level, charging, ChargeDisplay.stripes(kind),
                family == DisplayRules.Family.LOW, family, value,
                "${part.label}, $value" + ChargeDisplay.spoken(kind),
                full = kind == ChargeDisplay.Kind.FULL_ON_CHARGER,
            )
        }
        return BudsRowModel(s.name, boxes, "${s.name}: " + boxes.joinToString("; ") { it.description })
    }
}

/** Where a device's readings come from, drawn as a glyph before its status text (HANDOVER §3 SourceMark). */
enum class ReadingSource {
    /** battery-sync runs on the device: the phone and a watch with our app. Full data. */
    SYNC,

    /** Bluetooth battery level only: earbuds, headphones, controllers and the rest. */
    BLUETOOTH,

    /** Read by the battery-sync Mac app and sent over Bluetooth: the Mac itself and devices only the Mac sees. */
    MAC,

    /** A battery sensor the user ticked in their Home Assistant (device id `ha:<entity_id>`). */
    HOME_ASSISTANT;

    companion object {
        fun of(kind: DeviceKind): ReadingSource = when (kind) {
            DeviceKind.PHONE, DeviceKind.WATCH -> SYNC
            DeviceKind.LAPTOP -> MAC
            else -> BLUETOOTH
        }

        /** Like [of(kind)], but a device only the Mac sees is [MAC] and a Home Assistant row is [HOME_ASSISTANT], whatever its kind. */
        fun of(state: BatteryState): ReadingSource = when {
            state.fromMac -> MAC
            HomeAssistant.isHaDevice(state.deviceId) -> HOME_ASSISTANT
            else -> of(state.kind)
        }
    }
}
