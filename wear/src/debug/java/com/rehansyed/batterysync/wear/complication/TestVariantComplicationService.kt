package com.rehansyed.batterysync.wear.complication

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageType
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
        val mode = NeutralImage.entries.firstOrNull { it.name == variant } ?: NeutralImage.NONE
        val base = buildCombined(this, phone.withReach(true), watch, ComplicationStyle.get(this), now, mode)
        return probe(variant, base as LongTextComplicationData, stateIconRes(phone, now, ComplicationStyle.get(this))) ?: base
    }

    /**
     * Probe variants for measuring what Analog M4 does with its `InlineImage ... source=COMPLICATION.SMALL_IMAGE`: the same data as
     * [buildCombined] with a SmallImage of the probe's kind in EVERY state. WHITE_PHOTO / GREEN / RED are bitmaps of the phone glyph;
     * PKG_ICON / PKG_PHOTO are an Icon from the face's own package resource (baseline_smartphone_white_48).
     */
    private fun probe(variant: String, d: LongTextComplicationData, res: Int): ComplicationData? {
        fun bmp(color: Int) = Icon.createWithBitmap(ColourIcons.bitmap(this, res, color))
        val (icon, type) = when (variant) {
            "WHITE_PHOTO" -> bmp(Color.WHITE) to SmallImageType.PHOTO
            "GREEN" -> bmp(Color.GREEN) to SmallImageType.ICON
            "RED" -> bmp(Color.RED) to SmallImageType.ICON
            "PKG_ICON", "PKG_PHOTO" -> {
                val rs = packageManager.getResourcesForApplication(FACE_PACKAGE)
                val id = rs.getIdentifier("baseline_smartphone_white_48", "drawable", FACE_PACKAGE)
                Icon.createWithResource(FACE_PACKAGE, id) to (if (variant == "PKG_PHOTO") SmallImageType.PHOTO else SmallImageType.ICON)
            }
            else -> return null
        }
        return LongTextComplicationData.Builder(d.text, d.contentDescription!!)
            .setTitle(d.title).setMonochromaticImage(d.monochromaticImage)
            .setSmallImage(SmallImage.Builder(icon, type).setAmbientImage(Icon.createWithResource(this, res).setTint(Color.WHITE)).build())
            .setTapAction(d.tapAction).build()
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? = null

    companion object {
        const val PREFS = "test-variant"
        private const val FACE_PACKAGE = "com.amoledwatchfaces.analogm4"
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
