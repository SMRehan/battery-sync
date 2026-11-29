package com.rehansyed.batterysync.predictions

import android.content.Context
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.PredictionEntity
import com.rehansyed.batterysync.shared.Certainty
import com.rehansyed.batterysync.shared.Observation
import com.rehansyed.batterysync.shared.PredictionKind
import com.rehansyed.batterysync.shared.PredictionRules
import com.rehansyed.batterysync.shared.PredictionScoring
import com.rehansyed.batterysync.shared.PredictionStatus
import com.rehansyed.batterysync.shared.ResolvedPrediction
import com.rehansyed.batterysync.shared.TrackRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Stores every prediction the app makes, resolves it when the event happens (or expires it)
 * and exposes the track record per device and kind.
 *
 * At most one prediction is open per device and kind. It keeps its first made-at while it is
 * open; its predicted time is replaced only when it moves by more than the kind's threshold
 * (see [PredictionRules.shouldRemake]).
 */
class PredictionTracker private constructor(context: Context) {
    private val dao = BatteryDatabase.get(context).dao()
    private val lock = Mutex()
    private val connected = HashMap<String, Boolean>()
    private val lastStateTs = HashMap<String, Long>()

    /**
     * Stores or refreshes the open prediction for ([deviceId], [kind]) and returns the row to show.
     * @param targetLevel level the prediction is about, or for LEVEL_AT_USUAL_CHARGE the level expected then.
     */
    suspend fun make(deviceId: String, kind: PredictionKind, nowMs: Long, predictedAtMs: Long, targetLevel: Int?): PredictionEntity =
        lock.withLock {
            val open = dao.openPredictions().filter { it.deviceId == deviceId && it.kind == kind.name }
            val current = open.maxByOrNull { it.madeAtMs }
            // At most one open: anything older than the newest is dropped from the score.
            open.filter { it !== current }.forEach { dao.updatePrediction(it.copy(status = PredictionStatus.EXPIRED.name)) }
            if (current == null) {
                val row = PredictionEntity(
                    deviceId = deviceId, kind = kind.name, madeAtMs = nowMs, predictedAtMs = predictedAtMs, targetLevel = targetLevel,
                )
                return@withLock row.copy(id = dao.insertPrediction(row))
            }
            val remake = PredictionRules.shouldRemake(kind, current.predictedAtMs, current.targetLevel, predictedAtMs, targetLevel, nowMs)
            val next = when {
                remake -> current.copy(predictedAtMs = predictedAtMs, targetLevel = targetLevel)
                kind == PredictionKind.LEVEL_AT_USUAL_CHARGE && current.targetLevel != targetLevel -> current.copy(targetLevel = targetLevel)
                else -> current
            }
            if (next != current) dao.updatePrediction(next)
            next
        }

    /** Drops the open prediction without scoring it (the condition behind it no longer holds). */
    suspend fun withdraw(deviceId: String, kind: PredictionKind) = lock.withLock {
        dao.openPredictions().filter { it.deviceId == deviceId && it.kind == kind.name }
            .forEach { dao.updatePrediction(it.copy(status = PredictionStatus.EXPIRED.name)) }
    }

    /**
     * Feeds one observation of a device and resolves or expires its open predictions.
     * For accessories, [isConnected] drives the connect event that resolves earbuds predictions.
     */
    suspend fun observe(
        deviceId: String,
        level: Int,
        charging: Boolean,
        nowMs: Long,
        isConnected: Boolean = true,
        stateTimestampMs: Long = nowMs,
    ) = lock.withLock {
        val wasConnected = connected[deviceId]
        val lastTs = lastStateTs[deviceId]
        val connectEvent = isConnected && (
            wasConnected == false ||
                (lastTs != null && stateTimestampMs != lastTs && stateTimestampMs - lastTs > RECONNECT_GAP_MS)
            )
        connected[deviceId] = isConnected
        lastStateTs[deviceId] = stateTimestampMs
        val obs = Observation(nowMs, level, charging, connectEvent)
        dao.openPredictions().filter { it.deviceId == deviceId }.forEach { p ->
            val kind = PredictionKind.entries.firstOrNull { it.name == p.kind } ?: return@forEach
            when (PredictionRules.resolve(kind, p.targetLevel, p.madeAtMs, p.predictedAtMs, obs)) {
                PredictionStatus.RESOLVED -> dao.updatePrediction(
                    p.copy(
                        actualAtMs = nowMs,
                        errorMin = PredictionRules.errorMin(nowMs, p.predictedAtMs),
                        status = PredictionStatus.RESOLVED.name,
                    ),
                )
                PredictionStatus.EXPIRED -> dao.updatePrediction(p.copy(status = PredictionStatus.EXPIRED.name))
                PredictionStatus.OPEN -> Unit
            }
        }
    }

    /** Every stored prediction, newest first. */
    fun records(): Flow<List<PredictionEntity>> = dao.observePredictions(1000)

    /** Track record of one kind on one device, null until something has been resolved. */
    fun trackRecord(deviceId: String, kind: PredictionKind): Flow<TrackRecord?> =
        records().map { PredictionScoring.trackRecord(resolved(it, deviceId, kind)) }

    /** How sure the notification may sound about this prediction now (same record test as the app's PredictionRow). */
    suspend fun certainty(deviceId: String, kind: PredictionKind): Certainty =
        Certainty.of(PredictionScoring.trackRecord(resolved(dao.predictions(deviceId, kind.name, 500), deviceId, kind)))

    /** The line shown under that prediction: track record or "Learning: N more days". */
    fun trackRecordText(deviceId: String, kind: PredictionKind): Flow<String> =
        records().map { PredictionScoring.text(resolved(it, deviceId, kind)) }

    companion object {
        private const val RECONNECT_GAP_MS = 30 * 60_000L

        @Volatile private var instance: PredictionTracker? = null

        fun get(context: Context): PredictionTracker = instance ?: synchronized(this) {
            instance ?: PredictionTracker(context.applicationContext).also { instance = it }
        }

        /** Resolved predictions of ([deviceId], [kind]) as scoring input. */
        fun resolved(all: List<PredictionEntity>, deviceId: String, kind: PredictionKind): List<ResolvedPrediction> =
            all.filter { it.deviceId == deviceId && it.kind == kind.name && it.status == PredictionStatus.RESOLVED.name }
                .mapNotNull { p -> p.errorMin?.let { e -> p.actualAtMs?.let { ResolvedPrediction(it, e) } } }
    }
}
