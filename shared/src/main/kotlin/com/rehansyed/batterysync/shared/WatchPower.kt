package com.rehansyed.batterysync.shared

/**
 * The watch's [ChargeState] from BatteryManager's status and plugged extras. Pure, so it is unit-tested without Android.
 *
 * On its dock and holding (status NOT_CHARGING while plugged) the watch is [ChargeState.NOT_CHARGING], so the display
 * says "Plugged in" ([ChargeDisplay.Kind.PLUGGED]) rather than "Charging"; [BatteryState.isCharging] is false then.
 */
object WatchPower {
    /** BatteryManager.BATTERY_STATUS_CHARGING / NOT_CHARGING / FULL. */
    const val STATUS_CHARGING = 2
    const val STATUS_NOT_CHARGING = 4
    const val STATUS_FULL = 5

    fun chargeState(status: Int, plugged: Boolean): ChargeState = when {
        status == STATUS_CHARGING -> ChargeState.CHARGING
        status == STATUS_FULL -> ChargeState.FULL
        !plugged -> ChargeState.DISCHARGING
        status == STATUS_NOT_CHARGING -> ChargeState.NOT_CHARGING
        // Plugged with a status that says nothing: as before, on power means charging.
        else -> ChargeState.CHARGING
    }

    /** On a power source, charging or not: what a power-connected broadcast expects the next read to show. */
    fun onPower(state: BatteryState): Boolean = state.isCharging || state.chargeState == ChargeState.NOT_CHARGING
}
