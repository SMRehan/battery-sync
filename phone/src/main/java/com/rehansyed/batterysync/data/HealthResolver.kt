package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.privileged.PrivilegedBattery
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.HealthCandidate
import com.rehansyed.batterysync.shared.HealthChoice
import com.rehansyed.batterysync.shared.HealthEstimate
import com.rehansyed.batterysync.shared.HealthEstimator
import com.rehansyed.batterysync.shared.HealthLine
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HealthPick
import com.rehansyed.batterysync.shared.HealthSeries
import com.rehansyed.batterysync.shared.HealthText
import java.util.TimeZone

/**
 * Everything one health refresh produces.
 *
 * @property candidates every method that has a reading now (live, or its last stored value for device data).
 * @property pick the choice (user's method or automatic) and whether the chosen method had to be replaced.
 * @property shown the figure every surface displays: the choice, except a flat 100 Android index that nobody asked for.
 * @property estimates [candidates] as estimates with capacity, for the method rows.
 * @property lines the health-over-time chart lines.
 */
data class HealthResolution(
    val candidates: List<HealthCandidate>,
    val pick: HealthPick,
    val shown: HealthCandidate?,
    val designMah: Double?,
    val estimates: List<HealthEstimate>,
    val lines: List<HealthLine>,
)

/**
 * The one place that decides which battery health figure the phone shows. The monitor service (notification,
 * card, stat tile, summaries) and the Battery health screen both call [resolve], so they always agree; the
 * method choice comes from [AppSettings.healthMethodOverride] and the order from [HealthChoice].
 */
object HealthResolver {
    private val estimator = HealthEstimator()

    /**
     * Reads every method, records the device figures into [HealthHistory], picks the figure to show and, when
     * there is one, saves it as the last known health.
     */
    suspend fun resolve(context: Context, reader: BatteryReader, settings: AppSettings, nowMs: Long): HealthResolution {
        val app = context.applicationContext
        val store = PrivilegedStore(app)
        val history = HealthHistory(app)
        val design = settings.designCapacityMah.takeIf { it > 0 } ?: reader.designCapacityMah()
        val sessions = Repository.get(app).sessions(BatteryReader.PHONE_ID)

        val fresh = HealthText.privilegedFresh(store.lastPayloadMs, store.lastValidMs, store.lastMismatchMs, store.lastIntervalS, nowMs)
        val kernelNow = if (fresh) PrivilegedBattery.parse(store.lastPayload)?.healthPct else null
        val androidNow = reader.read()?.systemHealthPct?.toDouble()
        kernelNow?.let { history.record(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, it, store.lastPayloadMs) }
        androidNow?.let { history.record(HealthMethod.SYSTEM_STATE_OF_HEALTH, it, nowMs) }

        val candidates = buildList {
            // Device data: the live value, else the last stored one (the pick ranks it by age).
            kernelNow?.let { add(HealthCandidate(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, it, store.lastPayloadMs)) }
                ?: history.latest(HealthMethod.PRIVILEGED_LEARNED_CAPACITY)?.let { add(HealthCandidate(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, it.healthPct, it.timestampMs)) }
            androidNow?.let { add(HealthCandidate(HealthMethod.SYSTEM_STATE_OF_HEALTH, it, nowMs)) }
                ?: history.latest(HealthMethod.SYSTEM_STATE_OF_HEALTH)?.let { add(HealthCandidate(HealthMethod.SYSTEM_STATE_OF_HEALTH, it.healthPct, it.timestampMs)) }
            if (design != null) {
                listOf(HealthMethod.CHARGE_COUNTER, HealthMethod.CURRENT_INTEGRATION)
                    .mapNotNull { estimator.estimate(it, sessions, design) }
                    .forEach { e -> add(HealthCandidate(e.method, e.healthPct, nowMs, e.sessionsUsed, e.spreadPct)) }
            }
        }
        val pick = HealthChoice.pick(candidates, HealthChoice.parse(settings.healthMethodOverride), nowMs)
        val shown = pick.chosen?.takeIf { pick.overridden || HealthChoice.isRealCapacity(it) }
        shown?.let { LastHealth(app).save(it, store.lastIntervalS) }

        val tz = TimeZone.getDefault().getOffset(nowMs).toLong()
        return HealthResolution(
            candidates = candidates,
            pick = pick,
            shown = shown,
            designMah = design,
            estimates = candidates.map { HealthEstimate(it.method, (design ?: 0.0) * it.healthPct / 100, it.healthPct, it.sessionsUsed, it.spreadPct) },
            lines = HealthSeries.build(sessions, design, history.readAll(), estimator, tz),
        )
    }
}
