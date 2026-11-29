package com.rehansyed.batterysync.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Context
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.privileged.PrivilegedBattery
import com.rehansyed.batterysync.privileged.PrivilegedStore
import com.rehansyed.batterysync.shared.CycleBand
import com.rehansyed.batterysync.shared.CycleCounts
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.OwnCycleEstimate
import com.rehansyed.batterysync.shared.SessionRow
import com.rehansyed.batterysync.shared.WearSession
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Everything the Cycles section and the headline need, read once. */
data class CycleData(
    val android: Int?,
    val kernel: Int?,
    val own: OwnCycleEstimate?,
    val privileged: PrivilegedBattery?,
) {
    val best get() = CycleCounts.best(android, kernel, own)
}

private object CycleLoader {
    private var cached: CycleData? = null
    private var cachedAtMs = 0L

    /** Loaded off the main thread; the two call sites on screen share one result for a minute. */
    suspend fun load(ctx: Context): CycleData = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - cachedAtMs < 60_000 }?.let { return@withContext it }
        val app = ctx.applicationContext
        val reader = BatteryReader(app)
        val priv = PrivilegedBattery.parse(PrivilegedStore(app).lastPayload)
        val db = BatteryDatabase.get(app)
        val rows = db.dao().sessions(BatteryReader.PHONE_ID, 100_000)
            .groupBy { it.startMs }.map { (_, group) ->
                val r = group.firstOrNull { it.method == "CHARGE_COUNTER" } ?: group.first()
                SessionRow(r.startMs, r.endMs, r.startLevel, r.endLevel, r.chargedMah.takeIf { it > 0 }, false)
            }
        val sessions = DrainMath.tidySessions(rows).filter { !it.ongoing }
            .map { WearSession(it.startMs, it.endMs, it.startLevel, it.endLevel, it.mah) }
        val firstReading = runCatching {
            db.openHelper.readableDatabase.query("SELECT MIN(timestampMs) FROM reading WHERE deviceId = ?", arrayOf<Any?>(BatteryReader.PHONE_ID)).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }
        }.getOrNull()
        CycleData(
            android = BatteryReader.cycleCountOf(reader.stickyIntent()),
            kernel = priv?.cycleCount,
            own = CycleCounts.ownEstimate(sessions, firstReading),
            privileged = priv,
        ).also { cached = it; cachedAtMs = now }
    }
}

@Composable
private fun rememberCycleData(): State<CycleData?> {
    val ctx = LocalContext.current
    return produceState<CycleData?>(null) { value = CycleLoader.load(ctx) }
}

/** "312 cycles · Android" or "~240 cycles · estimate"; null until loaded or when nothing is known. For the Health tile and the phone card. */
@Composable
fun rememberCycleHeadline(): State<String?> {
    val data = rememberCycleData()
    return remember(data) { derivedStateOf { data.value?.best?.headline } }
}

/** The Cycles section of the Battery health screen: every source side by side, then what the battery reports about itself. */
@Composable
fun CyclesSection() {
    val data by rememberCycleData()
    val d = data ?: return
    val rows = CycleCounts.rows(d.android, d.kernel, d.own)
    val priv = d.privileged
    val bands = CycleCounts.bands(priv?.cycleCountsRaw)
    val facts = batteryFacts(priv)
    if (rows.isEmpty() && bands == null && facts.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cycles", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        rows.forEach { r -> CycleLine(r.label, r.count, r.note) }
        facts.forEach { (name, value) -> CycleLine(name, value, null) }
        bands?.let { CycleHistogram(it) }
    }
}

/** Manufacturing and first-use dates, and design against full capacity in mAh; a missing value has no row. */
private fun batteryFacts(p: PrivilegedBattery?): List<Pair<String, String>> {
    p ?: return emptyList()
    return listOfNotNull(
        p.manufacturingDateS?.let { "Manufactured" to CycleCounts.dateText(it * 1000) },
        p.firstUsageDateS?.let { "First used" to CycleCounts.dateText(it * 1000) },
        p.chargeFullDesignUah?.let { "Design capacity" to "${it / 1000} mAh" },
        p.chargeFullUah?.let { full ->
            "Full capacity" to "${full / 1000} mAh" + (p.healthPct?.let { " (%.0f%%)".format(Locale.ENGLISH, it) } ?: "")
        },
    )
}

@Composable
private fun CycleLine(name: String, value: String, note: String?) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            note?.let { Text(it, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(value, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(start = 12.dp))
    }
}

/** One bar per level band, labelled with the band's lower edge; the semantics text lists every band. */
@Composable
private fun CycleHistogram(bands: List<CycleBand>) {
    val bar = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = labelColor, fontSize = 10.sp)
    val peak = bands.maxBy { it.count }
    val desc = "Cycle counts by battery level band: " + bands.joinToString(", ") { "${it.label} ${it.count}" }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("By battery level", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Text("Charge the kernel counted in each level band. Most in ${peak.label}.", style = BatteryType.bodyMedium, color = labelColor)
        Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = desc }) {
            val labelH = 14.dp.toPx()
            val chartH = size.height - labelH
            val slot = size.width / bands.size
            val barW = slot * 0.62f
            bands.forEachIndexed { i, b ->
                val x = i * slot + (slot - barW) / 2
                drawRoundRect(track, Offset(x, 0f), Size(barW, chartH), CornerRadius(3.dp.toPx()))
                val h = (chartH * b.share).coerceAtLeast(2.dp.toPx())
                drawRoundRect(bar, Offset(x, chartH - h), Size(barW, h), CornerRadius(3.dp.toPx()))
                val text = b.label.substringBefore('-')
                val m = measurer.measure(text, style)
                drawText(m, topLeft = Offset(i * slot + (slot - m.size.width) / 2, chartH + 2.dp.toPx()))
            }
        }
        Text("Level band in %, by its lower edge", style = BatteryType.bodyMedium, color = labelColor)
    }
}
