package com.rehansyed.batterysync.shared

/**
 * Linked devices: two or more rows that are one physical device shown as ONE (a mouse with an Easy-Switch button has a Bluetooth
 * address per host, so every Mac and the phone see it under a different id; a keyboard the Mac reads twice, once with an address and
 * once without). Pure: the stored links and icons in, the device list the whole app shows out.
 *
 * A link is stored as `member id → lead id` ([Links]); the lead is the row the group shows up as (its id, name and settings). A group is
 * the lead and every id that points at it. The view ([apply]) is applied once, where the device list is read, so the Devices list, widgets,
 * notification, watch, Mac snapshot and history all see one device.
 *
 * Among the rows of a group the freshest reading wins: a connected row beats one that is not, then the newest reading ([DisplayRules.readingMs]).
 */
object DeviceLinks {
    /** member id to lead id. A lead is never a key; ids that are not in the map are on their own. */
    typealias Links = Map<String, String>

    /** The id of the group [id] belongs to (its lead): [id] itself unless it is linked to another row. */
    fun leadOf(id: String, links: Links): String = links[id] ?: id

    /** True when [id] is in a group of two or more rows (as the lead or as a member). */
    fun isLinked(id: String, links: Links): Boolean = id in links || links.containsValue(id)

    /** Every id of the group [id] belongs to, the lead first, the rest by id; just [id] when it is not linked. */
    fun membersOf(id: String, links: Links): List<String> {
        val lead = leadOf(id, links)
        val rest = links.filterValues { it == lead }.keys.sorted()
        return listOf(lead) + rest
    }

    /** [links] after [id] (and every row linked to it) joined the group of [target]; the group keeps [target]'s lead. Linking a row to itself or to its own group changes nothing. */
    fun link(links: Links, id: String, target: String): Links {
        val lead = leadOf(target, links)
        if (leadOf(id, links) == lead) return links
        val joining = membersOf(id, links)
        val out = LinkedHashMap(links)
        joining.forEach { out[it] = lead }
        return out
    }

    /**
     * [links] after [id] left its group. A member just goes. When it is the lead, the first of the others (by id) takes over as lead and the
     * rest follow it. A group left with a single row is gone.
     */
    fun unlink(links: Links, id: String): Links {
        val members = membersOf(id, links)
        if (members.size < 2) return links
        val out = LinkedHashMap(links)
        if (members.first() == id) {
            val rest = members.drop(1)
            rest.forEach { out.remove(it) }
            val newLead = rest.first()
            rest.drop(1).forEach { out[it] = newLead }
        } else out.remove(id)
        return out
    }

    /**
     * [links] after the row [old] was folded into the row [new] (two rows that are one device): [old] leaves its group, [new] joins the group
     * [old] was in (a link the user made is not lost), and [old] stays on as a member of [new]'s group even though its row is gone. That
     * alias is what lets a widget whose device choice named [old] resolve to [new] ([leadOf], `DeviceChoice.followingLinks`), and links the old id
     * to the device again should an old build send it once more.
     */
    fun replaceRow(links: Links, old: String, new: String): Links {
        val others = membersOf(old, links).filter { it != old }
        val without = unlink(links, old)
        val anchor = others.firstOrNull()
        val joined = if (anchor == null || leadOf(new, without) == leadOf(anchor, without)) without else link(without, new, anchor)
        return link(joined, old, new)
    }

    /** [links] with a row's id changed from [old] to [new] (the row's id updated, e.g. a device that got a Bluetooth address): the link follows it, as member or lead. */
    fun rename(links: Links, old: String, new: String): Links {
        if (old == new) return links
        val out = LinkedHashMap<String, String>()
        for ((k, v) in links) out[if (k == old) new else k] = if (v == old) new else v
        return out.filter { (k, v) -> k != v }
    }

    /** The icon override of a group: the lead's, else any member's (so an icon picked on one row survives linking it to another). */
    private fun iconOf(group: List<BatteryState>, leadId: String, icons: Map<String, String>): String? =
        icons[leadId] ?: group.firstNotNullOfOrNull { icons[it.deviceId] }

    /** The row of [group] whose reading counts: connected first, then the newest reading. */
    private fun freshest(group: List<BatteryState>): BatteryState =
        group.sortedWith(compareByDescending<BatteryState> { it.connected }.thenByDescending { DisplayRules.readingMs(it) }.thenBy { it.deviceId }).first()

    /**
     * The device list as the app shows it: each group of linked rows collapsed into one (the lead's id, name and kind, the freshest
     * row's reading and source), each device's picked icon in [BatteryState.icon]. A group whose lead is not in [states] (hidden, gone)
     * shows as the lowest id among the rows that are; a group with one row left in [states] is that row as it is.
     */
    fun apply(states: List<BatteryState>, links: Links, icons: Map<String, String> = emptyMap()): List<BatteryState> {
        if (links.isEmpty() && icons.isEmpty()) return states
        val out = ArrayList<BatteryState>(states.size)
        val done = HashSet<String>()
        for (s in states) {
            val lead = leadOf(s.deviceId, links)
            if (!done.add(lead)) continue
            val group = states.filter { leadOf(it.deviceId, links) == lead }
            if (group.size == 1) {
                val key = iconOf(group, lead, icons) ?: s.icon
                out += if (key == s.icon) s else s.copy(icon = key)
                continue
            }
            val head = group.firstOrNull { it.deviceId == lead } ?: group.minBy { it.deviceId }
            val best = freshest(group)
            out += best.copy(
                deviceId = head.deviceId,
                name = head.name,
                kind = if (head.kind != DeviceKind.OTHER) head.kind else best.kind,
                model = head.model ?: best.model,
                aliasFromBluetooth = head.aliasFromBluetooth ?: best.aliasFromBluetooth,
                vendorId = best.vendorId ?: head.vendorId,
                productId = best.productId ?: head.productId,
                icon = iconOf(group, lead, icons),
            )
        }
        return out
    }

    // ---- suggestions ----

    /** Two rows that look like the same device: [a] and [b] are device ids, [name] the shared name, [reason] the plain-words why. */
    data class Suggestion(val a: String, val b: String, val name: String, val reason: String) {
        /** The key under which "not the same device" is remembered: the two ids, in order. */
        val pairKey: String get() = pairKey(a, b)
    }

    fun pairKey(a: String, b: String): String = if (a <= b) "$a|$b" else "$b|$a"

    private fun nameKey(s: BatteryState): String = s.name.trim().lowercase()

    /** Has no Bluetooth address of its own: a device a Mac reads from its accessory list (`macdev:` id) or any id that is not an address. */
    private fun hasNoAddress(s: BatteryState): Boolean = MacMerge.normalizeAddress(s.deviceId) == null

    /**
     * Rows of [states] that look like one device and are not linked yet (and not in [dismissed] pair keys): the same name, and either the
     * same vendor and product ID (the Mac knew them for both) or one of them has no address. Different vendor or product IDs never match.
     * Only Bluetooth accessories take part, never the phone, the watch, a Mac or a Home Assistant sensor (a sensor has its own link in Home Assistant's settings).
     * Suggestions only: nothing is linked until the user says so.
     */
    fun suggestions(states: List<BatteryState>, links: Links = emptyMap(), dismissed: Set<String> = emptySet()): List<Suggestion> {
        val rows = states.filter { MacMerge.isMergeCandidate(it) && !HomeAssistant.isHaDevice(it.deviceId) && nameKey(it).isNotEmpty() }
        val out = ArrayList<Suggestion>()
        val seen = HashSet<String>()
        for (i in rows.indices) for (j in i + 1 until rows.size) {
            val x = rows[i]
            val y = rows[j]
            if (nameKey(x) != nameKey(y) || leadOf(x.deviceId, links) == leadOf(y.deviceId, links)) continue
            val ids = x.vendorId != null && x.productId != null && y.vendorId != null && y.productId != null
            if (ids && (x.vendorId != y.vendorId || x.productId != y.productId)) continue
            val reason = when {
                ids -> "Both report the same vendor and product ID."
                hasNoAddress(x) || hasNoAddress(y) -> "One of them has no Bluetooth address."
                else -> continue
            }
            val s = Suggestion(x.deviceId, y.deviceId, x.name, reason)
            if (s.pairKey in dismissed || !seen.add(s.pairKey)) continue
            out += s
        }
        return out
    }
}
