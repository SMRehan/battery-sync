package com.rehansyed.batterysync.wear.complication

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.wear.WearState

/**
 * Debug only: the combined complication with a switchable neutral image ([NeutralImage]) so the candidates can be compared on a test face
 * (design/wff-testface) after a charging to neutral change. The variant is set with SeedReceiver (`--es variant NONE|ICON_RES|PHOTO_RES|TRANSPARENT|WHITE|NODATA`);
 * NODATA is NONE with one NoData answer between a coloured and a neutral state, to force the face to drop what it kept.
 */
class TestVariantComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.LONG_TEXT) return null
        val phone = WearState.phone(this) ?: return NoDataComplicationData()
        val watch = WearState.watchState(this)
        val now = System.currentTimeMillis()
        val variant = variant(this)
        val coloured = ComplicationLookColoured.of(phone, watch, now)
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val wasColoured = prefs.getBoolean(KEY_WAS_COLOURED, false)
        prefs.edit().putBoolean(KEY_WAS_COLOURED, coloured).apply()
        if (variant == "NODATA" && wasColoured && !coloured && !prefs.getBoolean(KEY_SENT_NODATA, false)) {
            // First answer after the change is "no data"; the second (asked for right away) is the real one.
            prefs.edit().putBoolean(KEY_SENT_NODATA, true).apply()
            ComplicationDataSourceUpdateRequester.create(this, ComponentName(this, TestVariantComplicationService::class.java)).requestUpdateAll()
            return NoDataComplicationData()
        }
        prefs.edit().putBoolean(KEY_SENT_NODATA, false).apply()
        if (variant == "GATE" || variant == "GATE_EMPTY") {
            // The production path: today's data (SmallImage only while coloured) behind SmallImageGate, which answers once between a
            // coloured and a neutral state. GATE_EMPTY answers EmptyComplicationData instead of NoData, to compare what a face drops.
            val data = buildCombined(this, phone.withReach(true), watch, ComplicationStyle.get(this), now, NeutralImage.NONE)
            val key = "TestVariant:${request.complicationInstanceId}"
            return SmallImageGate.answer(Store(this), key, data) {
                ComplicationDataSourceUpdateRequester.create(this, ComponentName(this, TestVariantComplicationService::class.java)).requestUpdate(request.complicationInstanceId)
            }.let { if (variant == "GATE_EMPTY" && it is NoDataComplicationData) androidx.wear.watchface.complications.data.EmptyComplicationData() else it }
        }
        val mode = NeutralImage.entries.firstOrNull { it.name == variant } ?: NeutralImage.NONE
        return buildCombined(this, phone.withReach(true), watch, ComplicationStyle.get(this), now, mode)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = null

    private class Store(c: Context) : SmallImageGate.Store {
        private val p = c.getSharedPreferences("test-gate", Context.MODE_PRIVATE)
        override fun had(key: String) = p.getBoolean("had:$key", false)
        override fun setHad(key: String, value: Boolean) = p.edit().putBoolean("had:$key", value).apply()
        override fun pending(key: String) = p.getBoolean("pending:$key", false)
        override fun setPending(key: String, value: Boolean) = p.edit().putBoolean("pending:$key", value).apply()
    }

    companion object {
        const val PREFS = "test-variant"
        private const val KEY_VARIANT = "variant"
        private const val KEY_WAS_COLOURED = "wasColoured"
        private const val KEY_SENT_NODATA = "sentNoData"

        fun variant(c: Context): String = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_VARIANT, "NONE") ?: "NONE"
        fun setVariant(c: Context, v: String) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_VARIANT, v).apply()
    }
}

/** Whether the combined data would carry a coloured image now (charging or critical, either device). */
private object ComplicationLookColoured {
    fun of(phone: BatteryState, watch: BatteryState?, now: Long): Boolean =
        com.rehansyed.batterysync.shared.ComplicationLook.ownsColour(lookOf(phone, now)) ||
            (watch?.let { com.rehansyed.batterysync.shared.ComplicationLook.ownsColour(lookOf(it, now)) } ?: false)
}
