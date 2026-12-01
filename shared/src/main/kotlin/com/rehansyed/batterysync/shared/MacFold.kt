package com.rehansyed.batterysync.shared

/**
 * Folds the leftovers of the old address-less Mac rows: a device a Mac once sent without a Bluetooth address is stored as
 * `macdev:<name>|<KIND>` ([MacMerge.accessoryId]). A Mac that now sends the same device with its address (and vendor and product ID)
 * makes a second, addressed row, so the device is listed twice, the old one not connected. [plan] says which old rows belong to which
 * addressed row; the phone moves the readings across and drops the old row (`MacStore.foldAddressless`).
 *
 * A `macdev:` row folds into an addressed row only when that row is the one clear match:
 * - the addressed row is seen by the same Mac (it supplies the row, is also seen by it, or supplied a value);
 * - the same name (trimmed, any case), kinds equal or one of them OTHER, and vendor and product ID equal where both rows have them;
 * - and no other addressed row could match (two candidates: nothing folds, the user links them if they are one device).
 */
object MacFold {
    /** The old row [fromId] (`macdev:...`) belongs to the addressed row [intoId]. */
    data class Fold(val fromId: String, val intoId: String)

    private fun nameKey(s: BatteryState) = s.name.trim().lowercase()

    private fun seenByMac(row: BatteryState, macId: String): Boolean =
        row.viaMacId == macId || row.alsoMacs?.containsKey(macId) == true || row.valueSources.orEmpty().values.any { MacMerge.macIdOfSource(it) == macId }

    private fun sameDevice(old: BatteryState, row: BatteryState): Boolean {
        if (nameKey(old) != nameKey(row) || nameKey(old).isEmpty()) return false
        if (old.kind != row.kind && old.kind != DeviceKind.OTHER && row.kind != DeviceKind.OTHER) return false
        val ids = old.vendorId != null && old.productId != null && row.vendorId != null && row.productId != null
        return !ids || (old.vendorId == row.vendorId && old.productId == row.productId)
    }

    /** The folds for [rows] (every stored row, linked or not). Rows are never both source and target; a pass that has run leaves nothing to fold. */
    fun plan(rows: List<BatteryState>): List<Fold> {
        val addressed = rows.filter { MacMerge.normalizeAddress(it.deviceId) != null && MacMerge.isMergeCandidate(it) }
        val out = ArrayList<Fold>()
        for (old in rows) {
            if (!old.deviceId.startsWith(MacMerge.NO_ADDRESS_PREFIX) || !old.fromMac) continue
            val mac = old.viaMacId ?: continue
            val matches = addressed.filter { seenByMac(it, mac) && sameDevice(old, it) }
            if (matches.size == 1) out += Fold(old.deviceId, matches.single().deviceId)
        }
        return out
    }
}
