package com.rehansyed.batterysync.shared

/**
 * One row, two writers: the watch's own report over the Data Layer (rich, every 15 min or on a level
 * change) and the Bluetooth battery level of the bonded watch (fresher, plain). The newer timestamp
 * decides level, charge state and connection; richer fields the newer reading lacks come from the other,
 * and an older reading never overwrites a newer one.
 */
object FreshestReading {
    /** The state to store after [incoming] arrives on top of [existing] (null = nothing stored yet). */
    fun merge(existing: BatteryState?, incoming: BatteryState): BatteryState {
        if (existing == null) return incoming
        val incomingNewer = incoming.timestampMs >= existing.timestampMs
        val fresh = if (incomingNewer) incoming else existing
        val other = if (incomingNewer) existing else incoming
        // The watch app's own report (its device name and model) beats a Bluetooth reading of the bonded watch. A row the watch app
        // never reported is named by the newest Bluetooth reading, so a rename on the phone shows up; once the watch app has reported,
        // a plain Bluetooth reading no longer changes the name.
        val nameFromIncoming = incoming.appVersionCode != null || existing.name.isBlank() || existing.appVersionCode == null
        val named = if (nameFromIncoming) incoming else existing
        return fresh.copy(
            name = named.name,
            model = named.model,
            kind = if (fresh.kind == DeviceKind.OTHER) other.kind else fresh.kind,
            chargeState = if (fresh.chargeState == ChargeState.UNKNOWN) other.chargeState else fresh.chargeState,
            currentMa = fresh.currentMa ?: other.currentMa,
            temperatureC = fresh.temperatureC ?: other.temperatureC,
            voltageMv = fresh.voltageMv ?: other.voltageMv,
            healthPct = fresh.healthPct ?: other.healthPct,
            minutesToTarget = fresh.minutesToTarget ?: other.minutesToTarget,
            nextPrediction = fresh.nextPrediction ?: other.nextPrediction,
            appVersionCode = fresh.appVersionCode ?: other.appVersionCode,
            appVersionName = fresh.appVersionName ?: other.appVersionName,
            appInstallAllowed = fresh.appInstallAllowed ?: other.appInstallAllowed,
            chargingRotationAllowed = fresh.chargingRotationAllowed ?: other.chargingRotationAllowed,
            chargingAutoAllowed = fresh.chargingAutoAllowed ?: other.chargingAutoAllowed,
            // A Bluetooth reading knows nothing of the turn: keep the watch's own report's, unless that report is the fresh one.
            chargingTurns = if (fresh.appVersionCode != null) fresh.chargingTurns else other.chargingTurns,
            capacityMah = fresh.capacityMah ?: other.capacityMah,
            capacitySamples = fresh.capacitySamples ?: other.capacitySamples,
            readingAtMs = listOfNotNull(fresh.readingAtMs, other.readingAtMs).maxOrNull(),
        )
    }
}
