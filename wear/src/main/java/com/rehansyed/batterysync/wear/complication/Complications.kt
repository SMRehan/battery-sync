package com.rehansyed.batterysync.wear.complication

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ColorRamp
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountUpTimeReference
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.ComplicationLook
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.wear.R
import com.rehansyed.batterysync.wear.WearState
import java.time.Instant

/** Wear colours (DESIGN.md "Wear": dark only, tone 80). */
internal object WearColors {
    val phone = Color.parseColor("#B4D273")
    val accessory = Color.parseColor("#82D2E8")
    val low = Color.parseColor("#FFB4AB")
    val stale = Color.parseColor("#909284")

    /** Complication state colours: charging green, low amber, critical red (full on the charger keeps the family colour). */
    val charging = Color.parseColor("#6FDD8B")
    val lowAmber = Color.parseColor("#FFC247")
    val critical = Color.parseColor("#FF5449")
}

private fun text(s: String): ComplicationText = PlainComplicationText.Builder(s).build()

/** "1h"-style age that keeps counting on the watch with no further pushes. */
private fun ageText(state: BatteryState): ComplicationText =
    TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountUpTimeReference(Instant.ofEpochMilli(state.timestampMs)))
        .build()

/** Applies "not connected" to the phone reading: a reading is live only while the phone is reachable. */
internal fun BatteryState.withReach(reachable: Boolean): BatteryState = if (reachable) this else copy(connected = false)

private fun familyColor(s: BatteryState): Int = if (s.kind == DeviceKind.PHONE) WearColors.phone else WearColors.accessory

/** The colour of the device's complication images and ranged arc: stale grey, else by its look (charging green, low amber, critical red, otherwise the family's). */
internal fun stateColor(s: BatteryState, now: Long): Int = when {
    DisplayRules.isStale(s, now) -> WearColors.stale
    else -> when (ComplicationLook.of(s, now)) {
        ComplicationLook.State.CHARGING -> WearColors.charging
        ComplicationLook.State.LOW -> WearColors.lowAmber
        ComplicationLook.State.CRITICAL -> WearColors.critical
        ComplicationLook.State.FULL, ComplicationLook.State.NORMAL -> familyColor(s)
    }
}

/** The device's state icon: its glyph for the look in the chosen [style], or the not-connected glyphs (DESIGN.md "State lives in the icon"). */
internal fun stateIconRes(s: BatteryState, now: Long, style: GlyphStyle): Int {
    val stale = DisplayRules.isStale(s, now)
    return when {
        s.kind == DeviceKind.PHONE && stale -> R.drawable.ic_bs_phoneoff
        s.kind == DeviceKind.WATCH && stale -> R.drawable.ic_bs_watchoff
        stale -> R.drawable.ic_bs_unlinked
        else -> ComplicationIcons.glyph(s.kind, ComplicationLook.of(s, now), style)
    }
}

/** The tiles' colour (and the ring's): the family colours, unchanged by the complication redesign. */
internal fun tileColor(s: BatteryState, now: Long): Int = when (DisplayRules.family(s, now)) {
    DisplayRules.Family.PHONE -> WearColors.phone
    DisplayRules.Family.ACCESSORY -> WearColors.accessory
    DisplayRules.Family.LOW -> WearColors.low
    DisplayRules.Family.STALE -> WearColors.stale
}

/** The tiles' icon: the provisional badge glyphs, unchanged by the complication redesign. */
internal fun tileIconRes(s: BatteryState, now: Long): Int {
    val stale = DisplayRules.isStale(s, now)
    return when {
        s.kind == DeviceKind.PHONE && stale -> R.drawable.ic_bs_phoneoff
        s.kind == DeviceKind.WATCH && stale -> R.drawable.ic_bs_watchoff
        stale -> R.drawable.ic_bs_unlinked
        else -> ComplicationIcons.iconFor(s.kind, ChargeDisplay.of(s, now), s.level <= DisplayRules.DEFAULT_LOW_LEVEL)
    }
}

/**
 * Monochrome image (the face tints it; most faces replace the tint with their own colour, so the shape carries the state).
 * [ambient] is the face's ambient image (the combined complication puts the watch icon there).
 */
private fun mono(c: Context, res: Int, color: Int, ambient: Icon? = null): MonochromaticImage =
    MonochromaticImage.Builder(Icon.createWithResource(c, res).setTint(color))
        .apply { ambient?.let { setAmbientImage(it) } }
        .build()

/**
 * Full-colour image for faces that draw a SmallImage (type ICON: drawn as is, never tinted). The colour is baked into a bitmap so it
 * shows on every face. [ambient] is the face's ambient image: the same glyph in white by default (ambient screens stay mono).
 */
private fun colour(c: Context, res: Int, color: Int, ambient: Icon? = null): SmallImage =
    SmallImage.Builder(ColourIcons.bitmapIcon(c, res, color), SmallImageType.ICON)
        .setAmbientImage(ambient ?: Icon.createWithResource(c, res).setTint(Color.WHITE))
        .build()

/** Builds RANGED / SHORT / LONG / MONO / SMALL_IMAGE data for one device's reading. */
internal fun buildDeviceData(
    c: Context, type: ComplicationType, s: BatteryState, title: String,
    style: GlyphStyle = ComplicationStyle.get(c), now: Long = System.currentTimeMillis(),
): ComplicationData? {
    val stale = DisplayRules.isStale(s, now)
    val look = if (stale) ComplicationLook.State.NORMAL else ComplicationLook.of(s, now)
    val word = ComplicationLook.title(look)
    val desc = text(buildString {
        append("${s.name} ${s.level}%")
        append(ComplicationLook.spoken(look))
        if (stale) append(", not connected")
    })
    val levelText = text("${s.level}%")
    val res = stateIconRes(s, now, style)
    val color = stateColor(s, now)
    return when (type) {
        ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(s.level.toFloat(), 0f, 100f, desc)
            .setText(levelText)
            .setMonochromaticImage(mono(c, res, color))
            .setSmallImage(colour(c, res, color))
            .setColorRamp(ColorRamp(intArrayOf(color), false))
            .apply { if (stale) setTitle(ageText(s)) else word?.let { setTitle(text(it)) } }
            .build()
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(levelText, desc)
            .setMonochromaticImage(mono(c, res, color))
            .setSmallImage(colour(c, res, color))
            .setTitle(if (stale) ageText(s) else text(word ?: title))
            .build()
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            if (stale) text("${s.level}% · ${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago") else text(s.nextPrediction?.let { "${s.level}% · $it" } ?: "${s.level}%"),
            desc,
        ).setTitle(text(s.name)).setMonochromaticImage(mono(c, res, color)).setSmallImage(colour(c, res, color)).build()
        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(mono(c, res, color), desc).build()
        ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(colour(c, res, color), desc).build()
        else -> null
    }
}

private fun sample(kind: DeviceKind, level: Int, name: String, charge: ChargeState = ChargeState.DISCHARGING) = BatteryState(
    deviceId = kind.name.lowercase(), name = name, kind = kind, level = level,
    chargeState = charge, timestampMs = System.currentTimeMillis(),
)

/** Phone battery: RANGED_VALUE, SHORT_TEXT, LONG_TEXT, MONOCHROMATIC_IMAGE, SMALL_IMAGE (full colour). */
class PhoneComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val phone = WearState.phone(this) ?: return NoDataComplicationData()
        val reachable = WearState.phoneReachable(this)
        return buildDeviceData(this, request.complicationType, phone.withReach(reachable), "Phone")
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.PHONE, 82, "Phone", ChargeState.CHARGING), "Phone")
}

/** The watch's own battery, measured on the watch, so always live. */
class WatchComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val watch = WearState.watchState(this) ?: return NoDataComplicationData()
        return buildDeviceData(this, request.complicationType, watch, "Watch")
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.WATCH, 100, "Watch"), "Watch")
}

/**
 * Combined phone + watch (decision 15). Faces in the Amoled Watchfaces family (Rehan's
 * Analog M4) detect the U+FEFF text prefix and draw `[watch icon] <watch %> [phone icon] 82%`,
 * taking the watch icon from the ambient image. Other faces draw `[phone icon] 82%`.
 */
class CombinedComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.LONG_TEXT) return null
        val phone = WearState.phone(this)?.withReach(WearState.phoneReachable(this)) ?: return NoDataComplicationData()
        val watch = WearState.watchState(this)
        return buildCombined(this, phone, watch, ComplicationStyle.get(this), System.currentTimeMillis())
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        if (type == ComplicationType.LONG_TEXT) buildCombined(this, sample(DeviceKind.PHONE, 82, "Phone", ChargeState.CHARGING), sample(DeviceKind.WATCH, 100, "Watch"), ComplicationStyle.get(this), System.currentTimeMillis()) else null
}

/**
 * The combined complication's data. Text keeps the U+FEFF prefix; each device's icon follows its own state: the phone's in the
 * (monochromatic and SmallImage) image, the watch's in the AMBIENT image of both, the slot Analog M4 reads for the watch icon.
 */
internal fun buildCombined(c: Context, phone: BatteryState, watch: BatteryState?, style: GlyphStyle, now: Long): ComplicationData {
    val stale = DisplayRules.isStale(phone, now)
    val body = if (stale) "\uFEFF${phone.level}% ${DisplayRules.shortAge(DisplayRules.ageMs(phone, now))}" else "\uFEFF${phone.level}%"
    val phoneRes = stateIconRes(phone, now, style)
    val phoneColor = stateColor(phone, now)
    val watchRes = watch?.let { stateIconRes(it, now, style) } ?: R.drawable.ic_bs_watch
    val watchColor = watch?.let { stateColor(it, now) } ?: WearColors.accessory
    val phoneLook = if (stale) ComplicationLook.State.NORMAL else ComplicationLook.of(phone, now)
    val watchLook = watch?.let { ComplicationLook.of(it, now) } ?: ComplicationLook.State.NORMAL
    val desc = "Phone ${phone.level}%${ComplicationLook.spoken(phoneLook)}" +
        (watch?.let { ", watch ${it.level}%${ComplicationLook.spoken(watchLook)}" } ?: "")
    return LongTextComplicationData.Builder(text(body), text(desc))
        .setTitle(text(phone.name))
        .setMonochromaticImage(mono(c, phoneRes, phoneColor, Icon.createWithResource(c, watchRes).setTint(watchColor)))
        .setSmallImage(colour(c, phoneRes, phoneColor, ColourIcons.bitmapIcon(c, watchRes, watchColor)))
        .build()
}

/** The lowest connected accessory: its icon, level, and type as title. */
class LowestComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val now = System.currentTimeMillis()
        val lowest = WearState.devices(this).filter { !DisplayRules.isStale(it, now) }.minByOrNull { it.level }
            ?: return NoDataComplicationData()
        return buildDeviceData(this, request.complicationType, lowest, lowest.kind.name.lowercase())
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.CONTROLLER, 12, "Controller"), "controller")
}
