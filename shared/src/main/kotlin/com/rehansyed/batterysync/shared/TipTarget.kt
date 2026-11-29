package com.rehansyed.batterysync.shared

/** Which Android settings page a tip's button opens. */
enum class TipTarget(val label: String) {
    /** The Pixel's charging optimisation page (Adaptive charging). */
    CHARGING("Charging settings"),
    BATTERY_SAVER("Battery saver"),

    /** This app's own settings page, always available. */
    APP("App settings"),
}

/** Picks the settings page for a tip. Pure, so it is unit-tested. */
object TipTargets {
    /** Targets to try for [tipKey], best first. [TipTarget.APP] always ends the list. */
    fun candidates(tipKey: String?): List<TipTarget> = when (tipKey) {
        Tips.KEY_HOT, Tips.KEY_FULL -> listOf(TipTarget.CHARGING, TipTarget.BATTERY_SAVER, TipTarget.APP)
        else -> listOf(TipTarget.BATTERY_SAVER, TipTarget.APP)
    }

    /** The first candidate for [tipKey] that [resolves]; [TipTarget.APP] if none does. */
    fun choose(tipKey: String?, resolves: (TipTarget) -> Boolean): TipTarget =
        candidates(tipKey).firstOrNull { it == TipTarget.APP || resolves(it) } ?: TipTarget.APP
}
