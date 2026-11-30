package com.rehansyed.batterysync.shared

/**
 * Which device battery-sync already has a Home Assistant battery sensor belongs to, so the phone and the watch (and any
 * Bluetooth device or Mac Home Assistant also knows) are not listed twice. Pure rules for the picker's "Same as ..." suggestion
 * and the one-time migration of sensors ticked before links existed; the sync and the screens live in the phone module.
 */
object HaLinks {
    /** A device battery-sync has that a sensor can be linked to. [names] are what Home Assistant may call it (alias, system name). */
    data class Target(
        val deviceId: String,
        /** What the picker says after "Same as": "this phone", the watch's or device's name. */
        val label: String,
        val kind: Kind,
        val names: List<String>,
        val manufacturer: String? = null,
        val model: String? = null,
        /** Normalised Bluetooth address of a Bluetooth device, else null. */
        val address: String? = null,
    )

    enum class Kind { PHONE, WATCH, BLUETOOTH, MAC }

    const val PHONE_ID = "phone"
    const val WATCH_ID = "watch"

    /**
     * The devices a sensor can be linked to, from the phone's device rows: this phone (named by its alias, [phoneModel] being Build.MODEL),
     * the watch, a Mac (`mac:<id>`) and every Bluetooth device (its address, or the id a Mac-only accessory has). Home Assistant's own
     * rows (`ha:`) are never targets.
     */
    fun targets(states: List<BatteryState>, phoneManufacturer: String?, phoneModel: String?): List<Target> = states.mapNotNull { s ->
        val id = s.deviceId
        when {
            HomeAssistant.isHaDevice(id) -> null
            id == PHONE_ID && s.kind == DeviceKind.PHONE -> Target(id, "this phone", Kind.PHONE, listOfNotNull(s.name, s.model, phoneModel), phoneManufacturer, s.model ?: phoneModel)
            id == WATCH_ID || s.kind == DeviceKind.WATCH -> Target(id, s.name, Kind.WATCH, listOfNotNull(s.name, s.model), null, s.model)
            id.startsWith(MacMerge.MAC_PREFIX) -> Target(id, s.name, Kind.MAC, listOfNotNull(s.name, s.model), null, null)
            else -> Target(id, s.name, Kind.BLUETOOTH, listOfNotNull(s.name, s.model), null, null, MacMerge.normalizeAddress(id.removePrefix("watchbt:")))
        }
    }

    /** The picker's words for a link: "Same as this phone", "Same as Pixel Watch". */
    fun sameAs(target: Target): String = "Same as ${target.label}"

    /** The words for a link id among [targets]; a link whose device is gone reads as its id. */
    fun sameAs(linkedDeviceId: String?, targets: List<Target>): String =
        if (linkedDeviceId == null) OWN_DEVICE else targets.firstOrNull { it.deviceId == linkedDeviceId }?.let(::sameAs) ?: "Same as $linkedDeviceId"

    const val OWN_DEVICE = "Show as its own device"

    private fun key(text: String?): String = text.orEmpty().lowercase().filter { it.isLetterOrDigit() }

    private fun isWatchModel(text: String?): Boolean = text.orEmpty().lowercase().let { "watch" in it }

    private fun nameKeys(c: HomeAssistant.Candidate): Set<String> =
        listOfNotNull(c.deviceName, c.name).map(::key).filter { it.isNotEmpty() }.toSet()

    /** How well [c] matches [t]: 0 no, 1 weak (model only), 2 name or model, 3 address or the device's own alias. */
    fun score(c: HomeAssistant.Candidate, t: Target): Int {
        val names = t.names.map(::key).filter { it.isNotEmpty() }.toSet()
        val modelKey = key(t.model)
        val hwModel = key(c.model)
        val hwName = key(c.deviceName)
        return when (t.kind) {
            Kind.BLUETOOTH -> when {
                t.address != null && c.btAddress != null && MacMerge.normalizeAddress(c.btAddress) == t.address -> 3
                nameKeys(c).any { it in names } -> 2
                else -> 0
            }
            Kind.PHONE -> when {
                hwName.isNotEmpty() && hwName in names -> 3
                isWatchModel(c.model) || isWatchModel(c.deviceName) -> 0
                modelKey.isNotEmpty() && hwModel == modelKey && (c.manufacturer == null || t.manufacturer == null || key(c.manufacturer) == key(t.manufacturer)) -> 2
                else -> 0
            }
            Kind.WATCH -> when {
                hwName.isNotEmpty() && hwName in names -> 3
                modelKey.isNotEmpty() && hwModel == modelKey -> 2
                else -> 0
            }
            Kind.MAC -> when {
                hwName.isNotEmpty() && hwName in names -> 3
                modelKey.isNotEmpty() && hwModel == modelKey -> 1
                else -> 0
            }
        }
    }

    /**
     * The device each candidate is the same as, only where that is clear. A candidate matching two devices equally, or a device
     * claimed by two sensors equally, has no suggestion: guessing wrong would hide a real device behind another one. Keys are entity ids.
     */
    fun suggest(candidates: List<HomeAssistant.Candidate>, targets: List<Target>): Map<String, String> {
        // Best target per candidate, or none when two tie.
        val best = mutableMapOf<String, Pair<Target, Int>>()
        for (c in candidates) {
            val scored = targets.map { it to score(c, it) }.filter { it.second > 0 }
            val top = scored.maxOfOrNull { it.second } ?: continue
            val winners = scored.filter { it.second == top }
            if (winners.size == 1) best[c.entityId] = winners.single()
        }
        // Several sensors on the same target: the strongest wins when alone at that strength, else nobody.
        val out = mutableMapOf<String, String>()
        best.entries.groupBy { it.value.first.deviceId }.forEach { (deviceId, claims) ->
            val top = claims.maxOf { it.value.second }
            val winners = claims.filter { it.value.second == top }
            if (winners.size == 1) out[winners.single().key] = deviceId
        }
        return out
    }

    /**
     * Existing selections after the upgrade: a sensor not linked yet gets the suggestion when there is one ([suggest]); a sensor that
     * already has a link, or whose entity is not among [candidates] (Home Assistant no longer lists it), stays as it is. A Bluetooth
     * sensor the phone already filled in (its [HomeAssistant.Selection.btAddress] names an existing device) keeps that link.
     */
    fun migrate(
        selections: List<HomeAssistant.Selection>, candidates: List<HomeAssistant.Candidate>, targets: List<Target>,
    ): List<HomeAssistant.Selection> {
        val suggestions = suggest(candidates.filter { c -> selections.any { it.entityId == c.entityId && it.linkedDeviceId == null } }, targets)
        return selections.map { s ->
            when {
                s.linkedDeviceId != null -> s
                else -> {
                    val addr = MacMerge.normalizeAddress(s.btAddress)
                    val byAddress = addr?.let { a -> targets.filter { it.address == a }.let { m -> m.firstOrNull { it.deviceId == a } ?: m.firstOrNull() } }
                    val link = byAddress?.deviceId ?: suggestions[s.entityId]
                    if (link == null) s else s.copy(linkedDeviceId = link)
                }
            }
        }
    }

    /** The links of selections that changed, for a sync that moves data: entity id to (old link, new link). */
    fun changed(before: List<HomeAssistant.Selection>, after: List<HomeAssistant.Selection>): Map<String, Pair<String?, String?>> =
        after.mapNotNull { a -> before.firstOrNull { it.entityId == a.entityId }?.takeIf { it.linkedDeviceId != a.linkedDeviceId }?.let { a.entityId to (it.linkedDeviceId to a.linkedDeviceId) } }.toMap()
}
