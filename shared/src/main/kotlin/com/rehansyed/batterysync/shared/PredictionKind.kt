package com.rehansyed.batterysync.shared

import kotlin.math.abs

/**
 * Every prediction the app makes and scores. Stored by name in the `prediction` table.
 *
 * @property levelCrossing true when the event is the level reaching a target, so the predicted
 *   time keeps following the current rate even after it has passed; false when the event is
 *   about a moment (plug-in, first use) that does not move when it passes.
 * @property moveThresholdMin an open prediction is re-made only when the new predicted time
 *   differs from the stored one by more than this.
 * @property expireAfterMs an open prediction that is still open this long after it was made is
 *   dropped from the score; null = never.
 */
enum class PredictionKind(
    val levelCrossing: Boolean,
    val moveThresholdMin: Long,
    val expireAfterMs: Long?,
) {
    /** Phone: discharging level reaches the "charge again" level. */
    CHARGE_AGAIN(true, 15, 36 * HOUR_MS),

    /** Phone: discharging level reaches the empty level (default 10 %). */
    EMPTY_10(true, 15, 36 * HOUR_MS),

    /** Phone: battery left at the user's usual charging time; scored on when the plug-in happens. */
    LEVEL_AT_USUAL_CHARGE(false, 15, 36 * HOUR_MS),

    /** Charging: level reaches the charge alarm (or 100 %). */
    TARGET_CHARGE_ALARM(true, 15, 36 * HOUR_MS),

    /** Earbuds: need charging before the usual next use; scored on when they connect. */
    EARBUDS_BEFORE_USE(false, 15, 36 * HOUR_MS),

    /** Months until battery health reaches 80 %. Takes months to score, so it never expires. */
    HEALTH_80(false, 30 * 24 * 60L, null),

    /**
     * A slowly draining device (a Home Assistant battery camera or sensor): its level reaches its own alert level.
     * Drains take days to weeks, so it moves only by more than 6 h and is dropped after 30 days.
     */
    DEVICE_LOW(true, 6 * 60L, 30 * 24 * HOUR_MS),
}

private const val HOUR_MS = 3_600_000L

/** What an open prediction has turned into. */
enum class PredictionStatus { OPEN, RESOLVED, EXPIRED }

/** What the app saw at one moment, used to resolve open predictions. */
data class Observation(
    val nowMs: Long,
    val level: Int,
    val charging: Boolean,
    /** The device just connected (earbuds). */
    val connectEvent: Boolean = false,
)

/** Pure rules for storing, re-making and resolving predictions. */
object PredictionRules {
    /**
     * Whether an open prediction may be shown now. A level-crossing prediction whose time has
     * passed is stale (the level did not get there, or the device is plugged in): hide it
     * until the engine re-makes it.
     */
    fun showable(kind: PredictionKind, predictedAtMs: Long, nowMs: Long): Boolean = when (kind) {
        PredictionKind.CHARGE_AGAIN, PredictionKind.EMPTY_10, PredictionKind.TARGET_CHARGE_ALARM ->
            predictedAtMs >= nowMs - 60_000L
        else -> true
    }

    /** Earbuds' use counts if they connect up to this long before the predicted time. */
    const val EARLY_USE_WINDOW_MS = 3 * HOUR_MS

    /** Earbuds' use is given up this long after the predicted time. */
    const val LATE_USE_WINDOW_MS = 12 * HOUR_MS

    /** Signed error in whole minutes (actual minus predicted). */
    fun errorMin(actualMs: Long, predictedMs: Long): Int = Math.round((actualMs - predictedMs) / 60_000.0).toInt()

    /**
     * Whether an open prediction made for ([oldPredictedMs], [oldTarget]) should be replaced by a
     * new one ([newPredictedMs], [newTarget]). The first made-at is kept by the caller.
     */
    fun shouldRemake(
        kind: PredictionKind,
        oldPredictedMs: Long,
        oldTarget: Int?,
        newPredictedMs: Long,
        newTarget: Int?,
        nowMs: Long,
    ): Boolean {
        if (kind != PredictionKind.LEVEL_AT_USUAL_CHARGE && oldTarget != newTarget) return true
        if (!kind.levelCrossing && oldPredictedMs < nowMs) return false
        return abs(newPredictedMs - oldPredictedMs) > kind.moveThresholdMin * 60_000L
    }

    /** Decides what an open prediction has become, given what was just observed. */
    fun resolve(
        kind: PredictionKind,
        targetLevel: Int?,
        madeAtMs: Long,
        predictedAtMs: Long,
        obs: Observation,
    ): PredictionStatus {
        val resolved = when (kind) {
            PredictionKind.CHARGE_AGAIN, PredictionKind.EMPTY_10, PredictionKind.DEVICE_LOW ->
                !obs.charging && targetLevel != null && obs.level <= targetLevel
            PredictionKind.TARGET_CHARGE_ALARM ->
                obs.charging && targetLevel != null && obs.level >= targetLevel
            PredictionKind.LEVEL_AT_USUAL_CHARGE -> obs.charging
            PredictionKind.EARBUDS_BEFORE_USE ->
                obs.connectEvent && obs.nowMs >= predictedAtMs - EARLY_USE_WINDOW_MS
            PredictionKind.HEALTH_80 -> false
        }
        if (resolved) return PredictionStatus.RESOLVED
        val expired = when (kind) {
            PredictionKind.CHARGE_AGAIN, PredictionKind.EMPTY_10, PredictionKind.DEVICE_LOW -> obs.charging
            PredictionKind.TARGET_CHARGE_ALARM -> !obs.charging
            PredictionKind.EARBUDS_BEFORE_USE -> obs.nowMs > predictedAtMs + LATE_USE_WINDOW_MS
            else -> false
        } || (kind.expireAfterMs?.let { obs.nowMs - madeAtMs > it } ?: false)
        return if (expired) PredictionStatus.EXPIRED else PredictionStatus.OPEN
    }
}
