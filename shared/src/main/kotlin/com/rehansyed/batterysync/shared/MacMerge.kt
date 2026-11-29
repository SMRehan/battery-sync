package com.rehansyed.batterysync.shared

/**
 * The dedupe rule of docs/mac-companion.md section 5. A device seen by both the phone and the Mac joins by Bluetooth address
 * (name + kind only when the Mac gives no address). Per value (level, left, right, case, each charging flag) the phone's value
 * wins, unless the phone has none, or the Mac's reading is newer than the phone's newest reading of that same value by more than
 * [TOLERANCE_MS]. [BatteryState.valueSources] records which side each shown value came from.
 */
object MacMerge {
    /** Clock jitter allowance: the Mac must be MORE than this much newer (exactly 30 s is still the phone). */
    const val TOLERANCE_MS = 30_000L
    const val SRC_PHONE = "phone"
    const val SRC_MAC = "mac"
    /** Values Home Assistant supplied to a device the phone keeps itself ([HomeAssistant]); same rule, own label. */
    const val SRC_HOME_ASSISTANT = "ha"

    /** Device id of the Mac itself: `mac:<id>`. */
    const val MAC_PREFIX = "mac:"

    /** Id of a Mac-only device that has no Bluetooth address (not an accessory id any other path produces). */
    const val NO_ADDRESS_PREFIX = "macdev:"

    fun macDeviceId(macId: String): String = MAC_PREFIX + macId

    /** `AA:BB:CC:DD:EE:FF` from any of `aa:bb:...`, `AA-BB-...`, `aabbccddeeff`; null when [raw] is not 12 hex digits. */
    fun normalizeAddress(raw: String?): String? {
        if (raw == null) return null
        val hex = raw.filter { it != ':' && it != '-' && it != '.' && !it.isWhitespace() }.uppercase()
        if (hex.length != 12 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
        return hex.chunked(2).joinToString(":")
    }

    /** The kind the Mac reported; unknown names fall back to a guess from the device name. */
    fun kindOf(d: MacDevice): DeviceKind {
        val k = d.kind?.let { name -> DeviceKind.values().firstOrNull { it.name == name.uppercase() } }
        return if (k != null && k != DeviceKind.PHONE && k != DeviceKind.WATCH && k != DeviceKind.OTHER) k else Protocol.kindFromName(d.name.orEmpty())
    }

    private fun nameKey(name: String?): String = name.orEmpty().trim().lowercase()

    /** The id a device only the Mac sees is stored under: the normalised address, else `macdev:<name>|<KIND>`. */
    fun accessoryId(d: MacDevice): String =
        normalizeAddress(d.addr) ?: (NO_ADDRESS_PREFIX + nameKey(d.name) + "|" + kindOf(d).name)

    /** Rows the Mac may merge into: Bluetooth accessories, not the phone, the watch, the watch's own devices or the Mac. */
    fun isMergeCandidate(s: BatteryState): Boolean =
        s.kind != DeviceKind.PHONE && s.kind != DeviceKind.WATCH && s.kind != DeviceKind.LAPTOP &&
            s.deviceId != "phone" && s.deviceId != "watch" && !s.deviceId.startsWith("watchbt:") &&
            !s.deviceId.startsWith(MAC_PREFIX)

    /**
     * The phone's row for [d]: by normalised address (case and separator free); only when the Mac gave no address (or one that
     * is not an address) by name + kind. A Mac device with an address that no row has is NOT matched by name.
     */
    fun match(d: MacDevice, known: List<BatteryState>): BatteryState? {
        val candidates = known.filter(::isMergeCandidate)
        val addr = normalizeAddress(d.addr)
        if (addr != null) return candidates.firstOrNull { normalizeAddress(it.deviceId) == addr }
        val name = nameKey(d.name)
        if (name.isEmpty()) return null
        val kind = kindOf(d)
        return candidates.firstOrNull { nameKey(it.name) == name && it.kind == kind }
    }

    /** When the Mac read [d]: its own time, else the frame's, never later than [nowMs] (a fast Mac clock must not win forever). */
    fun readingAt(d: MacDevice, sentAtMs: Long, nowMs: Long): Long = minOf(d.readingAtMs ?: sentAtMs, nowMs)

    private fun levelOf(d: MacDevice): Int? =
        (d.level ?: listOfNotNull(d.left, d.right).minOrNull() ?: d.case)?.coerceIn(0, 100)

    /** True when [d] carries at least one value. */
    fun hasValues(d: MacDevice): Boolean = levelOf(d) != null

    /** A device only the Mac sees, as a normal accessory (id [id], default [accessoryId]); null without any level. */
    fun macOnly(d: MacDevice, macAtMs: Long, id: String = accessoryId(d)): BatteryState? {
        val level = levelOf(d) ?: return null
        val left = d.left?.coerceIn(0, 100)
        val right = d.right?.coerceIn(0, 100)
        val case = d.case?.coerceIn(0, 100)
        val sources = buildMap<String, String> {
            put("level", SRC_MAC)
            if (left != null) { put("left", SRC_MAC); if (d.leftCharging != null) put("leftCharging", SRC_MAC) }
            if (right != null) { put("right", SRC_MAC); if (d.rightCharging != null) put("rightCharging", SRC_MAC) }
            if (case != null) { put("case", SRC_MAC); if (d.caseCharging != null) put("caseCharging", SRC_MAC) }
        }
        val anyPart = left != null || right != null || case != null
        return BatteryState(
            deviceId = id, name = d.name?.takeIf { it.isNotBlank() } ?: d.addr ?: "Bluetooth device", kind = kindOf(d),
            level = level, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = macAtMs, readingAtMs = macAtMs,
            leftLevel = left, rightLevel = right, caseLevel = case,
            leftCharging = d.leftCharging.takeIf { left != null }, rightCharging = d.rightCharging.takeIf { right != null },
            caseCharging = d.caseCharging.takeIf { case != null },
            partsAtMs = if (anyPart) macAtMs else null,
            lastLeftLevel = left, leftSeenMs = if (left != null) macAtMs else null,
            lastRightLevel = right, rightSeenMs = if (right != null) macAtMs else null,
            lastCaseLevel = case, caseSeenMs = if (case != null) macAtMs else null,
            valueSources = sources, fromMac = true,
        )
    }

    /** The Mac itself as a device `mac:<id>`; null without an id or a battery level (a desktop Mac has no battery). */
    fun macState(info: MacInfo, sentAtMs: Long, nowMs: Long): BatteryState? {
        val id = info.id?.takeIf { it.isNotBlank() } ?: return null
        val b = info.battery ?: return null
        val level = b.level?.coerceIn(0, 100) ?: return null
        val charge = when {
            b.charging == true -> ChargeState.CHARGING
            b.external == true -> if (level >= 100) ChargeState.FULL else ChargeState.NOT_CHARGING
            b.charging == false || b.external == false -> ChargeState.DISCHARGING
            else -> ChargeState.UNKNOWN
        }
        val minutes = (if (charge == ChargeState.CHARGING) b.minutesToFull else b.minutesToEmpty)?.takeIf { it in 0 until 65_535 }
        return BatteryState(
            deviceId = macDeviceId(id), name = info.name?.takeIf { it.isNotBlank() } ?: info.model ?: "Mac",
            // The model id the Mac reports ("Mac14,9") is the secondary line under the computer name.
            model = info.name?.takeIf { it.isNotBlank() }?.let { n -> DeviceNaming.modelLine(n, info.model) }, kind = DeviceKind.LAPTOP,
            level = level, chargeState = charge, currentMa = b.instantCurrentMa ?: b.currentMa, temperatureC = b.tempC, voltageMv = b.voltageMv,
            healthPct = b.healthPct ?: healthOf(b.fullMah, b.designMah), minutesToTarget = minutes, connected = true, timestampMs = minOf(sentAtMs, nowMs),
            valueSources = mapOf("level" to SRC_MAC), fromMac = true,
            cycleCount = b.cycles?.takeIf { it >= 0 }, designCapacityMah = b.designMah?.takeIf { it > 0 },
            fullCapacityMah = b.fullMah?.takeIf { it > 0 }, batteryCondition = b.condition?.trim()?.takeIf { it.isNotEmpty() },
            adapterWatts = b.adapterW?.takeIf { it > 0 && b.external != false }, systemPowerW = b.systemW?.takeIf { it > 0f },
        )
    }

    /** Full charge capacity as a percentage of design, when the Mac sent both but no percentage. */
    private fun healthOf(full: Int?, design: Int?): Float? =
        if (full == null || design == null || design <= 0 || full <= 0) null else full * 100f / design

    private class Pick<T>(val value: T?, val src: String?)

    /**
     * [existing] (the phone's stored row for the device) merged with the Mac's reading [d] taken at [macAtMs].
     * A value the stored row took from the Mac earlier counts as the Mac's, not the phone's: the new Mac reading replaces it,
     * and one the Mac no longer reports is dropped.
     *
     * [source] labels the other side: [SRC_MAC], or [SRC_HOME_ASSISTANT] for a Home Assistant reading of a Bluetooth device
     * the phone shows (same rule; a value another source supplied earlier keeps that source's label and counts as the stored one).
     */
    fun merge(existing: BatteryState, d: MacDevice, macAtMs: Long, source: String = SRC_MAC): BatteryState {
        val prev = existing.valueSources.orEmpty()
        val levelAt = DisplayRules.readingMs(existing)
        fun partAt(seen: Long?): Long = seen ?: existing.partsAtMs ?: levelAt

        fun <T : Any> pick(key: String, phoneValue: T?, phoneAt: Long, macValue: T?): Pick<T> {
            val own = if (prev[key] == source) null else phoneValue
            val ownSrc = prev[key]?.takeIf { it != source } ?: SRC_PHONE
            return when {
                macValue == null -> Pick(own, own?.let { ownSrc })
                own == null -> Pick(macValue, source)
                macAtMs - phoneAt > TOLERANCE_MS -> Pick(macValue, source)
                else -> Pick(own, ownSrc)
            }
        }

        val leftAt = partAt(existing.leftSeenMs)
        val rightAt = partAt(existing.rightSeenMs)
        val caseAt = partAt(existing.caseSeenMs)
        val left = pick("left", existing.leftLevel, leftAt, d.left?.coerceIn(0, 100))
        val right = pick("right", existing.rightLevel, rightAt, d.right?.coerceIn(0, 100))
        val case = pick("case", existing.caseLevel, caseAt, d.case?.coerceIn(0, 100))
        val leftC = pick("leftCharging", existing.leftCharging, leftAt, d.leftCharging).takeIf { left.value != null }
        val rightC = pick("rightCharging", existing.rightCharging, rightAt, d.rightCharging).takeIf { right.value != null }
        val caseC = pick("caseCharging", existing.caseCharging, caseAt, d.caseCharging).takeIf { case.value != null }

        val lvl = pick("level", existing.level, levelAt, d.level?.coerceIn(0, 100))
        var level = lvl.value ?: existing.level
        var levelSrc = lvl.src ?: prev["level"] ?: SRC_PHONE
        // Earbuds' level is the lower bud (BudsMerge): when the Mac filled a bud but gave no level of its own, follow the buds.
        val budsFromMac = (left.src == source && left.value != null) || (right.src == source && right.value != null)
        if (d.level == null && existing.kind == DeviceKind.EARBUDS && budsFromMac) {
            listOfNotNull(left.value, right.value).minOrNull()?.let { level = it; levelSrc = source }
        }

        val picks = listOf(left, right, case, leftC, rightC, caseC)
        val anyMac = levelSrc == source || picks.any { it?.src == source }
        val anyOther = levelSrc != SRC_PHONE || picks.any { it?.src != null && it.src != SRC_PHONE }
        val sources = if (!anyOther) null else buildMap<String, String> {
            put("level", levelSrc)
            left.src?.let { put("left", it) }; right.src?.let { put("right", it) }; case.src?.let { put("case", it) }
            leftC?.src?.let { put("leftCharging", it) }; rightC?.src?.let { put("rightCharging", it) }; caseC?.src?.let { put("caseCharging", it) }
        }
        fun macSeen(p: Pick<Int>, last: Int?, seen: Long?) =
            if (p.src == source) p.value to maxOf(seen ?: 0L, macAtMs) else last to seen
        val (lastL, seenL) = macSeen(left, existing.lastLeftLevel, existing.leftSeenMs)
        val (lastR, seenR) = macSeen(right, existing.lastRightLevel, existing.rightSeenMs)
        val (lastC, seenC) = macSeen(case, existing.lastCaseLevel, existing.caseSeenMs)
        val partFromMac = listOf(left, right, case).any { it.src == source }
        val macKind = kindOf(d)

        return existing.copy(
            kind = if (existing.kind == DeviceKind.OTHER && macKind != DeviceKind.OTHER) macKind else existing.kind,
            level = level,
            leftLevel = left.value, rightLevel = right.value, caseLevel = case.value,
            leftCharging = leftC?.value, rightCharging = rightC?.value, caseCharging = caseC?.value,
            partsAtMs = if (partFromMac) maxOf(existing.partsAtMs ?: 0L, macAtMs) else existing.partsAtMs,
            lastLeftLevel = lastL, leftSeenMs = seenL, lastRightLevel = lastR, rightSeenMs = seenR, lastCaseLevel = lastC, caseSeenMs = seenC,
            readingAtMs = if (anyMac) maxOf(existing.readingAtMs ?: 0L, macAtMs) else existing.readingAtMs,
            valueSources = sources,
        )
    }

    /**
     * The source note under a device's hero when the Mac took part: (bold first sentence, rest), or null when every value is the phone's.
     * A device only the Mac sees is "From your Mac."; a merged one names the values the Mac supplied.
     */
    fun sourceNote(s: BatteryState, source: String = SRC_MAC): Pair<String, String>? {
        if (source == SRC_MAC && s.fromMac) return "From your Mac." to "Read by the battery-sync Mac app and sent over Bluetooth."
        val keys = s.valueSources.orEmpty().filterValues { it == source }.keys
        if (keys.isEmpty()) return null
        val names = buildList {
            if ("level" in keys) add("level")
            if ("left" in keys) add("left bud")
            if ("right" in keys) add("right bud")
            if ("case" in keys) add("case")
            if (keys.any { it.endsWith("Charging") }) add("charging state")
        }
        val list = if (names.size <= 1) names.joinToString() else names.dropLast(1).joinToString(", ") + " and " + names.last()
        return if (source == SRC_HOME_ASSISTANT) "Partly from Home Assistant." to "Home Assistant reported the $list more recently than this phone."
        else "Partly from your Mac." to "The Mac read the $list more recently than this phone."
    }

    /** Whether any shown value (level, a part level, a charging flag) differs: what decides a history row for a merged device. */
    fun shownChanged(old: BatteryState, new: BatteryState): Boolean =
        old.level != new.level || old.leftLevel != new.leftLevel || old.rightLevel != new.rightLevel || old.caseLevel != new.caseLevel ||
            old.leftCharging != new.leftCharging || old.rightCharging != new.rightCharging || old.caseCharging != new.caseCharging
}
