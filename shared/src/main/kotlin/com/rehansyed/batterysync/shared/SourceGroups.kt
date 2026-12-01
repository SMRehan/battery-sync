package com.rehansyed.batterysync.shared

/**
 * The Devices list grouped by where each reading comes from (docs/mac-companion.md "Several Macs", HANDOVER "Other sources: the Mac
 * and Home Assistant" and "Two Macs"). Pure: the phone's visible device list plus what each source says about itself in, ordered
 * groups out. Each group has a header (glyph, title, freshness, chevron target) and rows; a device seen by more than one source is
 * listed once, in the group of its freshest source, with a note ("also seen by MacBook Pro", "also in Home Assistant").
 *
 * - **This phone**: the phone's own Bluetooth devices and the battery-sync watch app (the phone itself is the hero card above).
 * - **One group per paired Mac**: the Mac as a row of its own (a Mac without a battery gets a row with an empty fill: "No battery ·
 *   reports 2 devices"), and the devices only that Mac supplies nested under it.
 * - **Home Assistant**: its sensors; "synced 4 min ago", or "unreachable since 18:10" in the error colour with rows "as of 18:10".
 */
object SourceGroups {
    enum class Kind { PHONE, MAC, HOME_ASSISTANT }

    enum class RowRole {
        /** A device of the phone's own, or a Home Assistant sensor. */
        DEVICE,

        /** A Mac that reports a battery: its `mac:<id>` row. */
        MAC,

        /** A Mac without a battery: no state, an empty fill and [Row.emptyText]. */
        MAC_NO_BATTERY,

        /** A device only the Mac above supplies: indented, with a guide line. */
        NESTED,
    }

    /** What the phone knows about a paired Mac besides its rows ([lastSyncMs]: its newest recorded snapshot; [transport]: "Bluetooth"). */
    data class MacHead(
        val id: String,
        val name: String,
        val desktop: Boolean = false,
        val lastSyncMs: Long? = null,
        val transport: String = "Bluetooth",
    )

    /** Home Assistant's own state: [lastSyncMs] is the last sync that worked; with [reachable] false the rows are shown "as of" their time. */
    data class HaHead(val reachable: Boolean, val lastSyncMs: Long?)

    data class Row(
        /** The device id (`macnb:<id>` for a Mac without a battery). */
        val id: String,
        val state: BatteryState?,
        val role: RowRole,
        val glyph: SourceGlyph,
        /** "via MacBook Pro": the source line of a nested row. */
        val sourceLine: String? = null,
        /** "also seen by MacBook Pro", "also in Home Assistant". */
        val note: String? = null,
        /** The Mac's name on its row without a battery. */
        val title: String? = null,
        /** The line of a Mac without a battery. */
        val emptyText: String? = null,
        /** Home Assistant unreachable: the time of the reading the row shows ("as of 18:10"). */
        val asOfMs: Long? = null,
        /**
         * The device is not connected: the row is drawn in the stale family with its last level, and [sourceLine] reads "last seen on
         * MacBook Pro, 1 d ago" instead of "via MacBook Pro", so it never reads as connected under its source.
         */
        val stale: Boolean = false,
    ) {
        val nested: Boolean get() = role == RowRole.NESTED
        val asOfText: String? get() = asOfMs?.let { "as of ${UsualTimes.clock(it)}" }
    }

    data class Group(
        val kind: Kind,
        val id: String,
        val title: String,
        /** The header's second text: "Bluetooth", "via Bluetooth · 1 min ago", "synced 4 min ago", "unreachable since 18:10". */
        val detail: String,
        val glyph: SourceGlyph,
        /** True while Home Assistant is unreachable: the detail is drawn in the error colour. */
        val error: Boolean,
        val rows: List<Row>,
        /** The device the header's chevron opens (the phone, `mac:<id>`); null: Home Assistant opens its source screen, a Mac without a battery has no page. */
        val opensDeviceId: String?,
    )

    const val PHONE_ID = "phone"
    const val NO_BATTERY_PREFIX = "macnb:"
    private const val SRC_PHONE = "phone"
    private const val SRC_HA = "ha"

    private fun macKey(id: String) = "mac:$id"

    /** The freshest source of [s] as a key (`phone`, `ha`, `mac:<id>`), null for a Mac row that names no Mac. */
    private fun freshestKey(s: BatteryState, fallbackMac: String?): String {
        val id = s.deviceId
        val level = s.valueSources?.get("level")
        return when {
            HomeAssistant.isHaDevice(id) -> SRC_HA
            id.startsWith(MacMerge.MAC_PREFIX) -> macKey(id.removePrefix(MacMerge.MAC_PREFIX))
            s.fromMac || s.kind == DeviceKind.LAPTOP ->
                (s.viaMacId ?: MacMerge.macIdOfSource(level) ?: fallbackMac)?.let(::macKey) ?: SRC_PHONE
            level == MacMerge.SRC_HOME_ASSISTANT -> SRC_HA
            MacMerge.isMacSource(level) ->
                (MacMerge.macIdOfSource(level) ?: s.viaMacId ?: fallbackMac)?.let(::macKey) ?: SRC_PHONE
            else -> SRC_PHONE
        }
    }

    /** Every source that reports [s]: the phone (a row it keeps itself), each Mac, Home Assistant. */
    private fun allKeys(s: BatteryState, fallbackMac: String?): Set<String> {
        val keys = LinkedHashSet<String>()
        val id = s.deviceId
        val values = s.valueSources.orEmpty().values
        val isMacRow = id.startsWith(MacMerge.MAC_PREFIX)
        if (HomeAssistant.isHaDevice(id)) keys += SRC_HA
        else if (isMacRow) keys += macKey(id.removePrefix(MacMerge.MAC_PREFIX))
        else {
            if (!s.fromMac && s.kind != DeviceKind.LAPTOP) keys += SRC_PHONE
            (s.viaMacId ?: if (s.fromMac) fallbackMac else null)?.let { keys += macKey(it) }
            s.alsoMacs?.keys?.forEach { keys += macKey(it) }
            values.forEach { v ->
                if (v == MacMerge.SRC_HOME_ASSISTANT) keys += SRC_HA
                else if (MacMerge.isMacSource(v)) (MacMerge.macIdOfSource(v) ?: s.viaMacId ?: fallbackMac)?.let { keys += macKey(it) }
            }
        }
        return keys
    }

    /** "last seen on MacBook Pro, 1 d ago": the line of a row whose device is not connected, under the source that last saw it. */
    fun lastSeenLine(sourceName: String, s: BatteryState, nowMs: Long): String =
        "last seen on $sourceName, ${BudsRow.ago(nowMs - DisplayRules.readingMs(s))}"

    private fun joinNames(names: List<String>): String =
        if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()

    /**
     * The ordered groups for [states] (the phone's own row is skipped: it is the hero card above the list). [macs] are the paired
     * Macs in the order to show them; a Mac that has rows but is not listed (just forgotten) still gets a group. [ha] is Home
     * Assistant's own state, null when it is not set up (its sensors, if any, still form a group).
     */
    fun group(
        states: List<BatteryState>,
        nowMs: Long,
        macs: List<MacHead> = emptyList(),
        ha: HaHead? = null,
        clock: (Long) -> String = UsualTimes::clock,
    ): List<Group> {
        val rows = states.filter { it.deviceId != PHONE_ID && it.kind != DeviceKind.PHONE }
        val fallbackMac = macs.firstOrNull()?.id

        // Macs: the paired ones, then any a row names that is not paired (anymore).
        val heads = LinkedHashMap<String, MacHead>()
        macs.forEach { heads[it.id] = it }
        for (s in rows) {
            val id = when {
                s.deviceId.startsWith(MacMerge.MAC_PREFIX) -> s.deviceId.removePrefix(MacMerge.MAC_PREFIX)
                s.fromMac -> s.viaMacId
                else -> null
            } ?: continue
            if (id !in heads) heads[id] = MacHead(id, s.viaMacName ?: s.name, s.viaMacDesktop == true)
        }
        fun nameOf(key: String): String = when (key) {
            SRC_PHONE -> "your phone"
            SRC_HA -> "Home Assistant"
            else -> key.removePrefix("mac:").let { id -> heads[id]?.name ?: rows.firstNotNullOfOrNull { it.alsoMacs?.get(id) } ?: "a Mac" }
        }

        val byFreshest = LinkedHashMap<String, MutableList<BatteryState>>()
        val seenBy = HashMap<String, Set<String>>()
        for (s in rows) {
            val key = freshestKey(s, fallbackMac)
            byFreshest.getOrPut(key) { ArrayList() } += s
            seenBy[s.deviceId] = allKeys(s, fallbackMac)
        }

        fun noteFor(s: BatteryState, own: String): String? {
            val others = seenBy[s.deviceId].orEmpty().filter { it != own }
            if (others.isEmpty()) return null
            val devices = others.filter { it != SRC_HA }.map(::nameOf)
            val parts = buildList {
                if (devices.isNotEmpty()) add("also seen by ${joinNames(devices)}")
                if (SRC_HA in others) add("also in Home Assistant")
            }
            return parts.joinToString(" · ")
        }

        val out = ArrayList<Group>()

        // This phone
        byFreshest[SRC_PHONE]?.takeIf { it.isNotEmpty() }?.let { list ->
            val watch = list.any { it.kind == DeviceKind.WATCH || it.deviceId == "watch" || it.deviceId.startsWith("watchbt:") }
            out += Group(
                Kind.PHONE, SRC_PHONE, "This phone", if (watch) "Bluetooth · watch app" else "Bluetooth", SourceGlyph.PHONE, false,
                list.map { s ->
                    val isWatch = s.kind == DeviceKind.WATCH || s.deviceId == "watch" || s.deviceId.startsWith("watchbt:")
                    Row(s.deviceId, s, RowRole.DEVICE, if (isWatch) SourceGlyph.SYNC else if (s.fromMac) SourceGlyph.LAPTOP else SourceGlyph.BLUETOOTH, note = noteFor(s, SRC_PHONE))
                },
                PHONE_ID,
            )
        }

        // One group per Mac
        for ((id, head) in heads) {
            val key = macKey(id)
            val mine = byFreshest[key].orEmpty()
            val self = mine.firstOrNull { it.deviceId == MacMerge.macDeviceId(id) }
            val nested = mine.filter { it !== self }
            val glyph = if (head.desktop || self?.viaMacDesktop == true) SourceGlyph.DESKTOP else SourceGlyph.LAPTOP
            val reported = rows.count { s -> s.deviceId != MacMerge.macDeviceId(id) && key in seenBy[s.deviceId].orEmpty() }
            val last = head.lastSyncMs ?: self?.let { DisplayRules.readingMs(it) } ?: nested.maxOfOrNull { DisplayRules.readingMs(it) }
            val detail = "via ${head.transport} · " + (last?.let { BudsRow.ago(nowMs - it) } ?: "not synced yet")
            val list = ArrayList<Row>()
            if (self != null) list += Row(self.deviceId, self, RowRole.MAC, SourceGlyph.SYNC)
            else if (head.desktop || head.lastSyncMs != null || nested.isNotEmpty()) {
                list += Row(
                    NO_BATTERY_PREFIX + id, null, RowRole.MAC_NO_BATTERY, SourceGlyph.SYNC, title = head.name,
                    emptyText = "No battery · reports $reported ${if (reported == 1) "device" else "devices"}",
                )
            }
            // A device that is not connected stays under the Mac that last saw it, but says so: stale, "last seen on <Mac> <age>".
            nested.forEach { s ->
                list += Row(
                    s.deviceId, s, RowRole.NESTED, glyph,
                    sourceLine = if (s.connected) "via ${head.name}" else lastSeenLine(head.name, s, nowMs),
                    note = noteFor(s, key), stale = !s.connected,
                )
            }
            out += Group(Kind.MAC, key, head.name, detail, glyph, false, list, self?.deviceId)
        }

        // Home Assistant
        val haRows = byFreshest[SRC_HA].orEmpty()
        if (ha != null || haRows.isNotEmpty()) {
            val reachable = ha?.reachable != false
            val synced = ha?.lastSyncMs?.takeIf { it > 0 } ?: haRows.maxOfOrNull { DisplayRules.readingMs(it) }
            val detail = when {
                !reachable -> "unreachable since ${synced?.let(clock) ?: "the last sync"}"
                synced != null -> "synced ${BudsRow.ago(nowMs - synced)}"
                else -> "not synced yet"
            }
            out += Group(
                Kind.HOME_ASSISTANT, SRC_HA, "Home Assistant", detail, SourceGlyph.HOME, !reachable,
                haRows.map { s ->
                    // Unreachable: "as of 18:10" already says it; reachable but the sensor is unavailable: last seen, like a Mac's device.
                    val lastSeen = !s.connected && reachable
                    Row(
                        s.deviceId, s, RowRole.DEVICE, SourceGlyph.HOME, note = noteFor(s, SRC_HA), asOfMs = if (reachable) null else DisplayRules.readingMs(s),
                        sourceLine = if (lastSeen) lastSeenLine("Home Assistant", s, nowMs) else null, stale = !s.connected,
                    )
                },
                null,
            )
        }
        return out
    }
}
