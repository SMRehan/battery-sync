package com.rehansyed.batterysync.wear.complication

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Icon
import androidx.core.content.res.ResourcesCompat
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.wear.R
import com.rehansyed.batterysync.wear.tile.TileCell
import com.rehansyed.batterysync.wear.tile.TileSnapshot

/** One arc of the ring bitmap. */
internal data class RingArc(val level: Int, val color: Int, val iconRes: Int)

/** What the ring bitmap shows: the arcs (outermost first) and the number or age in the middle. */
internal data class RingModel(val arcs: List<RingArc>, val centre: String, val centreColor: Int, val description: String)

internal object RingRenderer {
    private const val SIZE = 104
    private const val STROKE = 6f
    private const val GAP = 2f
    private const val MARGIN = 2f
    private const val ICON = 10
    private const val SWEEP = 270f
    private const val TRACK = 0xFF3B3C38.toInt()

    /** Phone, watch, then the lowest accessories, four arcs at most; centre = lowest live level, or the age while the phone is away. */
    fun model(snap: TileSnapshot): RingModel {
        val cells: List<TileCell> = snap.cells().take(4)
        val phone = snap.phone
        val away = phone == null || cells.first().color == TileSnapshot.WEAR_STALE
        val low = cells.filter { it.color != TileSnapshot.WEAR_STALE }.minByOrNull { it.level }
        val (centre, colour) = when {
            phone == null -> "--" to TileSnapshot.WEAR_STALE
            away -> cells.first().label to TileSnapshot.WEAR_STALE
            low != null -> "${low.level}" to low.color
            else -> "--" to TileSnapshot.WEAR_STALE
        }
        val desc = "All devices: " + cells.joinToString(", ") { it.description }
        return RingModel(cells.map { RingArc(it.level, it.color, it.iconRes) }, centre, colour, desc)
    }

    /** Renders the 104 x 104 px bitmap on a transparent background; [ambient] is the white outline version. */
    fun render(c: Context, m: RingModel, ambient: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val mid = SIZE / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        m.arcs.forEachIndexed { i, arc ->
            val r = mid - STROKE / 2 - MARGIN - i * (STROKE + GAP)
            val oval = RectF(mid - r, mid - r, mid + r, mid + r)
            val sweep = SWEEP * arc.level.coerceIn(0, 100) / 100f
            if (ambient) {
                paint.strokeCap = Paint.Cap.BUTT
                paint.strokeWidth = 2f
                paint.color = Color.WHITE
                if (sweep > 0f) canvas.drawArc(oval, -90f, sweep, false, paint)
            } else {
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = STROKE
                paint.color = TRACK
                canvas.drawArc(oval, -90f, SWEEP, false, paint)
                if (sweep > 0f) {
                    paint.color = arc.color
                    canvas.drawArc(oval, -90f, sweep, false, paint)
                }
            }
            // The device symbol sits at the start of its arc in the open top-left quarter; odd rings step left so neighbours never overlap.
            val x = mid - 3 - ICON - (if (i % 2 == 1) ICON + 2 else 0)
            val y = mid - r - ICON / 2f
            drawIcon(c, canvas, arc.iconRes, if (ambient) Color.WHITE else arc.color, x, y)
        }
        // Lowest level (or the age) in the hole, in that device's colour.
        val inner = mid - STROKE - MARGIN - (m.arcs.size - 1).coerceAtLeast(0) * (STROKE + GAP)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            color = if (ambient) Color.WHITE else m.centreColor
            textAlign = Paint.Align.CENTER
            textSize = 28f
            val fit = (inner * 2 - 6f) / measureText(m.centre).coerceAtLeast(1f)
            if (fit < 1f) textSize *= fit
        }
        canvas.drawText(m.centre, mid, mid - (text.ascent() + text.descent()) / 2f, text)
        return bmp
    }

    private fun drawIcon(c: Context, canvas: Canvas, res: Int, color: Int, x: Float, y: Float) {
        val d = ResourcesCompat.getDrawable(c.resources, res, null)?.mutate() ?: return
        d.setTint(color)
        d.setBounds(x.toInt(), y.toInt(), x.toInt() + ICON, y.toInt() + ICON)
        d.draw(canvas)
    }
}

/**
 * "All devices" ring: SMALL_IMAGE (PHOTO) with one 270 degree arc per device, drawn on the watch
 * (HANDOVER §8). Refreshed from [com.rehansyed.batterysync.wear.WearState.refreshComplications].
 */
class RingComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.SMALL_IMAGE) return null
        val snap = TileSnapshot.read(this)
        if (snap.phone == null && snap.watch == null) return NoDataComplicationData()
        return build(RingRenderer.model(snap))
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        if (type != ComplicationType.SMALL_IMAGE) return null
        val m = RingModel(
            listOf(
                RingArc(82, 0xFFB4D273.toInt(), ComplicationIcons.iconFor(DeviceKind.PHONE, ChargeDisplay.Kind.CHARGING, false)),
                RingArc(100, 0xFF82D2E8.toInt(), ComplicationIcons.iconFor(DeviceKind.WATCH, ChargeDisplay.Kind.FULL_ON_CHARGER, false)),
                RingArc(12, 0xFFFFB4AB.toInt(), ComplicationIcons.iconFor(DeviceKind.CONTROLLER, ChargeDisplay.Kind.NOT_CHARGING, true)),
                RingArc(58, 0xFF82D2E8.toInt(), R.drawable.ic_bs_buds),
            ),
            "12", 0xFFFFB4AB.toInt(), "All devices: phone 82, watch 100, controller 12 low, buds 58",
        )
        return build(m)
    }

    private fun build(m: RingModel): ComplicationData {
        val image = SmallImage.Builder(Icon.createWithBitmap(RingRenderer.render(this, m, ambient = false)), SmallImageType.PHOTO)
            .setAmbientImage(Icon.createWithBitmap(RingRenderer.render(this, m, ambient = true)))
            .build()
        return SmallImageComplicationData.Builder(image, PlainComplicationText.Builder(m.description).build())
            .setTapAction(ComplicationTap.openApp(this, ComplicationSource.RING, ComplicationType.SMALL_IMAGE))
            .build()
    }
}
