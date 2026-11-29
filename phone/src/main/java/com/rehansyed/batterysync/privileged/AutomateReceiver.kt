package com.rehansyed.batterysync.privileged

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BudParts
import com.rehansyed.batterysync.shared.BudsReadingDedupe
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Receives the Automate battery-info flow's broadcasts (contract v1, automate-flows/battery-info).
 * Anything without the right token is dropped and only noted for the "wrong token" banner.
 * Data is stored; nothing here has side effects beyond storage.
 */
class AutomateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PrivilegedStore.ACTION_DATA) return
        val store = PrivilegedStore(context)
        val now = System.currentTimeMillis()
        if (intent.getIntExtra("v", 0) != 1) return
        if (!store.tokenMatches(intent.getStringExtra("token"))) {
            store.recordMismatch(now)
            Log.w(TAG, "PRIVILEGED_DATA with a wrong token, dropped")
            return
        }
        val type = intent.getStringExtra("type")
        val payload = intent.getStringExtra("payload")?.takeIf { type == "data" && it.length < 64_000 }
        store.recordValid(
            nowMs = now,
            intervalS = intent.getIntExtra("interval_s", 900).coerceIn(60, 86_400),
            privileged = intent.getBooleanExtra("privileged", false),
            payload = payload,
            error = intent.getStringExtra("error")?.take(500),
        )
        if (payload == null) return
        val pending = goAsync()
        scope.launch {
            try {
                applyPayload(context, payload)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun applyPayload(context: Context, payload: String) = PrivilegedPayload.apply(context, payload, Source.AUTOMATE)

    private companion object {
        private const val TAG = "AutomateReceiver"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}

/** Applies a collector payload (Automate or Shizuku) to stored devices. */
object PrivilegedPayload {
    /** Copies per-bud levels onto known Bluetooth devices (matched by address). */
    suspend fun apply(context: Context, payload: String, source: Source) {
        val root = runCatching { Protocol.json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return
        val repo = Repository.get(context)
        val bt = root["bt"] as? JsonArray ?: return
        bt.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val addr = o.str("addr") ?: return@forEach
            fun lvl(k: String) = o.int(k)?.takeIf { it in 0..100 }
            val left = lvl("left"); val right = lvl("right"); val case = lvl("case")
            val existing = repo.deviceSettings(addr)
            val state = existing?.let {
                runCatching { Protocol.json.decodeFromString(com.rehansyed.batterysync.shared.BatteryState.serializer(), it.lastStateJson) }.getOrNull()
            }?.let { stored ->
                // The collector reports the device's own name: it is the model line when the stored title is the owner's alias.
                if (stored.model == null) stored.copy(model = com.rehansyed.batterysync.shared.DeviceNaming.modelLine(stored.name, o.str("name"))) else stored
            } ?: run {
                // A bonded device we have not seen connect: create it from Fast Pair's stored levels.
                val level = listOfNotNull(left, right, case).minOrNull() ?: return@forEach
                val name = o.str("name") ?: addr
                val kind = if (o.str("type")?.contains("Headset", ignoreCase = true) == true) com.rehansyed.batterysync.shared.DeviceKind.EARBUDS
                else Protocol.kindFromName(name)
                com.rehansyed.batterysync.shared.BatteryState(
                    deviceId = addr, name = name, kind = kind, level = level,
                    chargeState = com.rehansyed.batterysync.shared.ChargeState.UNKNOWN,
                    connected = o["connected"]?.jsonPrimitive?.booleanOrNull ?: false,
                    timestampMs = System.currentTimeMillis(),
                )
            }
            val now = System.currentTimeMillis()
            val parts = BudParts.of(left, right, case, o.bool("left_charging"), o.bool("right_charging"), o.bool("case_charging"))
            // A history row per reading that changed something (or every 15 minutes), so the buds get a plot.
            val last = repo.lastPartsReading(addr)
            val store = BudsReadingDedupe.shouldStore(
                parts,
                last?.let { BudParts(it.leftLevel, it.rightLevel, it.caseLevel, it.leftCharging, it.rightCharging, it.caseCharging) },
                last?.timestampMs, now,
            )
            repo.record(
                com.rehansyed.batterysync.shared.BudsMerge.apply(
                    state, left, right, case,
                    o.bool("left_charging"), o.bool("right_charging"), o.bool("case_charging"),
                    now,
                ),
                source,
                storeReading = store,
                parts = parts.takeIf { store },
                readingAtMs = now,
            )
        }
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.content
    private fun JsonObject.int(k: String) = this[k]?.jsonPrimitive?.intOrNull
    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull

}

/** Battery fields from the latest privileged payload (all optional; raw sysfs units). */
data class PrivilegedBattery(
    val chargeFullUah: Long?,
    val chargeFullDesignUah: Long?,
    val cycleCount: Int?,
    val healthIndiCap: Int?,
    val manufacturingDateS: Long?,
    val firstUsageDateS: Long?,
    val grantOk: Boolean?,
    /** Raw kernel `cycle_counts` string (one number per level band); see CycleCounts.bands. */
    val cycleCountsRaw: String? = null,
) {
    val healthPct: Double?
        get() = if (chargeFullUah != null && chargeFullDesignUah != null && chargeFullDesignUah > 0)
            chargeFullUah * 100.0 / chargeFullDesignUah else null

    companion object {
        fun parse(payload: String?): PrivilegedBattery? {
            payload ?: return null
            val root = runCatching { Protocol.json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
            val b = root["battery"] as? JsonObject
            val grant = root["grant"] as? JsonObject
            fun long(k: String) = b?.get(k)?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
            val grantOk = grant?.let { g ->
                listOf("BATTERY_STATS", "DUMP").all { k ->
                    ((g[k] as? JsonObject)?.get("rc")?.jsonPrimitive?.intOrNull ?: 1) == 0
                }
            }
            return PrivilegedBattery(
                chargeFullUah = long("charge_full"),
                chargeFullDesignUah = long("charge_full_design"),
                cycleCount = long("cycle_count")?.toInt(),
                healthIndiCap = long("health_indi_cap")?.toInt(),
                manufacturingDateS = long("manufacturing_date"),
                firstUsageDateS = long("first_usage_date"),
                grantOk = grantOk,
                cycleCountsRaw = b?.get("cycle_counts")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            )
        }

        @Suppress("unused")
        private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull
    }
}
