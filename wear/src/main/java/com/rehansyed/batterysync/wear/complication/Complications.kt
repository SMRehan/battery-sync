package com.rehansyed.batterysync.wear.complication

import android.content.Context
import android.graphics.Bitmap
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
import com.rehansyed.batterysync.shared.DeviceIcon
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.Viewer
import com.rehansyed.batterysync.wear.WearLevels
import com.rehansyed.batterysync.wear.R
import com.rehansyed.batterysync.wear.WearState
import java.time.Instant

/** Wear colours (DESIGN.md "Wear": dark only, tone 80). */
internal object WearColors {
    // Tile rings by connection level on the watch (WearLevels, from tokens.json): blue = the watch, purple = its own Bluetooth
    // devices, teal = through the phone. Green is only the charging complication below.
    val self = WearLevels.self.ring.toInt()
    val direct = WearLevels.direct.ring.toInt()
    val relayed = WearLevels.relayed.ring.toInt()
    val low = Color.parseColor("#FFB4AB")
    val stale = Color.parseColor("#909284")

    /** The only complication colours of ours: charging green and critical red. Every other look uses the face's colours. */
    val charging = Color.parseColor("#6FDD8B")
    val critical = Color.parseColor("#FF5449")
}

private fun text(s: String): ComplicationText = PlainComplicationText.Builder(s).build()

/** "1h"-style age that keeps counting on the watch with no further pushes. */
private fun ageText(state: BatteryState): ComplicationText =
    TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountUpTimeReference(Instant.ofEpochMilli(state.timestampMs)))
        .build()

/** Applies "not connected" to the phone reading: a reading is live only while the phone is reachable. */
internal fun BatteryState.withReach(reachable: Boolean): BatteryState = if (reachable) this else copy(connected = false)

/** The look a complication draws for a reading: a stale one is drawn as not connected, with no state of its own. */
internal fun lookOf(s: BatteryState, now: Long): ComplicationLook.State =
    if (DisplayRules.isStale(s, now)) ComplicationLook.State.NORMAL else ComplicationLook.of(s, now)

/** Our colour for a look ([ComplicationLook.ownsColour]): charging green, critical red; null means the face's own colours apply. */
internal fun lookColor(look: ComplicationLook.State): Int? = when {
    !ComplicationLook.ownsColour(look) -> null
    look == ComplicationLook.State.CHARGING -> WearColors.charging
    else -> WearColors.critical
}

/** Our colour for a device's complication (its icons and arc), or null for the face's colours. */
internal fun stateColor(s: BatteryState, now: Long): Int? = lookColor(lookOf(s, now))

/** The device's state icon: its glyph for the look in the chosen [style], or the not-connected glyphs (DESIGN.md "State lives in the icon"). */
internal fun stateIconRes(s: BatteryState, now: Long, style: GlyphStyle): Int {
    val stale = DisplayRules.isStale(s, now)
    return when {
        s.kind == DeviceKind.PHONE && stale -> R.drawable.ic_bs_phoneoff
        s.kind == DeviceKind.WATCH && stale -> R.drawable.ic_bs_watchoff
        stale -> R.drawable.ic_bs_unlinked
        else -> ComplicationIcons.glyph(DeviceIcon.resolve(s), ComplicationLook.of(s, now), style)
    }
}

/** The tiles' colour: the connection level's colour on the watch (critical red, not connected grey). */
internal fun tileColor(s: BatteryState, now: Long): Int = when (DisplayRules.family(s, now, viewer = Viewer.WATCH)) {
    DisplayRules.Family.SELF -> WearColors.self
    DisplayRules.Family.DIRECT -> WearColors.direct
    DisplayRules.Family.RELAYED -> WearColors.relayed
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
        else -> ComplicationIcons.iconFor(DeviceIcon.resolve(s), ChargeDisplay.of(s, now), s.level <= DisplayRules.DEFAULT_LOW_LEVEL)
    }
}

/**
 * The monochrome icon for a look: tinted green while charging and red when critical; every other look is left untinted so the
 * face draws it in its own colour.
 */
private fun monoIcon(c: Context, res: Int, look: ComplicationLook.State): Icon =
    Icon.createWithResource(c, res).apply { lookColor(look)?.let { setTint(it) } }

/** Monochrome image. [ambient] is the face's ambient image (the combined complication puts the watch icon there). */
private fun mono(c: Context, res: Int, look: ComplicationLook.State, ambient: Icon? = null): MonochromaticImage =
    MonochromaticImage.Builder(monoIcon(c, res, look))
        .apply { ambient?.let { setAmbientImage(it) } }
        .build()

/** The full-colour bitmap of a look: the whole glyph green while charging, red when critical, and plain white (neutral) otherwise. */
internal fun lookBitmap(c: Context, look: ComplicationLook.State, res: Int): Bitmap = ColourIcons.bitmap(c, res, lookColor(look) ?: Color.WHITE)

/**
 * Full-colour image for faces that draw a SmallImage (type ICON: drawn as is, never tinted), from [lookBitmap]. [ambient] is the
 * face's ambient image: the same glyph in white by default (ambient screens stay mono).
 */
private fun colour(c: Context, look: ComplicationLook.State, res: Int, ambient: Icon? = null): SmallImage =
    SmallImage.Builder(Icon.createWithBitmap(lookBitmap(c, look, res)), SmallImageType.ICON)
        .setAmbientImage(ambient ?: Icon.createWithResource(c, res).setTint(Color.WHITE))
        .build()

/**
 * What a complication carries in its SmallImage while nothing is charging or critical (the "neutral" look). Faces differ in which image
 * they draw and in what they do when a later update has none, so the choice is kept in one place ([NEUTRAL_IMAGE]) and tried on a test face
 * (design/wff-testface): see docs/watch-complications.md.
 */
internal enum class NeutralImage {
    /** No SmallImage (the monochromatic image alone, which a face tints itself). A face that keeps its last SmallImage keeps the coloured one. */
    NONE,

    /** The plain glyph resource as the SmallImage, untinted, type ICON. */
    ICON_RES,

    /** The same, type PHOTO. */
    PHOTO_RES,

    /** A 1 x 1 transparent SmallImage over the monochromatic image: it replaces a coloured image and draws nothing. */
    TRANSPARENT,

    /** The plain glyph as a white bitmap (what a SMALL_IMAGE-only slot always got). */
    WHITE,

    /**
     * No SmallImage in any state, coloured or not: the state shows in the glyph (bolt, "!") and in the monochromatic image's own tint. A face
     * that tints the monochromatic image itself (Analog M4) draws it in its own colour, so the colour of ours is lost there; nothing can stick.
     */
    NEVER,
}

/**
 * What the complications send as a SmallImage: nothing, in every state. A face keeps drawing the last SmallImage bitmap it was given when a
 * later update has none (Analog M4 kept the green bolt, and a NoData answer in between does not clear it), so none is ever sent. The state is
 * carried by the glyph (bolt, "!") and the tint of the monochromatic image, which a face does honour (green charging, red critical, none
 * otherwise so the face uses its own colour). Only the SMALL_IMAGE complication type, which must carry an image, has one.
 */
internal val NEUTRAL_IMAGE = NeutralImage.NEVER

/**
 * The combined complication is the exception: Analog M4 draws only the SmallImage there (see [buildCombined]), so it gets one in every
 * state; a white bitmap when neutral, which that face multiplies by its theme colour, replaces a coloured one at once and never goes stale.
 */
internal val COMBINED_NEUTRAL_IMAGE = NeutralImage.WHITE

/** The neutral SmallImage of [mode] for glyph [res] ([ambient] is the face's ambient image), or null for [NeutralImage.NONE]. */
internal fun neutralSmall(c: Context, res: Int, ambient: Icon?, mode: NeutralImage): SmallImage? {
    fun build(icon: Icon, type: SmallImageType) = SmallImage.Builder(icon, type)
        .setAmbientImage(ambient ?: Icon.createWithResource(c, res).setTint(Color.WHITE)).build()
    return when (mode) {
        NeutralImage.NONE, NeutralImage.NEVER -> null
        NeutralImage.ICON_RES -> build(Icon.createWithResource(c, res), SmallImageType.ICON)
        NeutralImage.PHOTO_RES -> build(Icon.createWithResource(c, res), SmallImageType.PHOTO)
        NeutralImage.TRANSPARENT -> build(Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)), SmallImageType.ICON)
        NeutralImage.WHITE -> build(Icon.createWithBitmap(ColourIcons.bitmap(c, res, Color.WHITE)), SmallImageType.ICON)
    }
}

/**
 * Builds RANGED / SHORT / LONG / MONO / SMALL_IMAGE data for one device's reading. The colour of ours is the tint of the monochromatic
 * image and the arc's colour ramp, only while charging or critical; otherwise neither is set, so a face uses its own colour. No SmallImage
 * is attached ([NEUTRAL_IMAGE]); the SMALL_IMAGE type, which must carry an image, gets the full-colour one while charging or critical and a
 * white one otherwise. Tapping it opens the watch app ([source] picks the request code).
 */
internal fun buildDeviceData(
    c: Context, type: ComplicationType, s: BatteryState, title: String, source: ComplicationSource,
    style: GlyphStyle = ComplicationStyle.get(c), now: Long = System.currentTimeMillis(), neutral: NeutralImage = NEUTRAL_IMAGE,
): ComplicationData? {
    val stale = DisplayRules.isStale(s, now)
    val look = lookOf(s, now)
    val word = ComplicationLook.title(look, s.level)
    val desc = text(buildString {
        append("${s.name} ${s.level}%")
        append(ComplicationLook.spoken(look, s.level))
        if (stale) append(", not connected")
    })
    val levelText = text("${s.level}%")
    val res = stateIconRes(s, now, style)
    val color = lookColor(look)
    val small = if (neutral == NeutralImage.NEVER) null else if (color != null) colour(c, look, res) else neutralSmall(c, res, null, neutral)
    val tap = ComplicationTap.openApp(c, source, type)
    return when (type) {
        ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(s.level.toFloat(), 0f, 100f, desc)
            .setText(levelText)
            .setMonochromaticImage(mono(c, res, look))
            .setSmallImage(small)
            .apply { color?.let { setColorRamp(ColorRamp(intArrayOf(it), false)) } }
            .apply { if (stale) setTitle(ageText(s)) else word?.let { setTitle(text(it)) } }
            .setTapAction(tap)
            .build()
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(levelText, desc)
            .setMonochromaticImage(mono(c, res, look))
            .setSmallImage(small)
            .setTitle(if (stale) ageText(s) else text(word ?: title))
            .setTapAction(tap)
            .build()
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            if (stale) text("${s.level}% · ${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago") else text(s.nextPrediction?.let { "${s.level}% · $it" } ?: "${s.level}%"),
            desc,
        ).setTitle(text(s.name)).setMonochromaticImage(mono(c, res, look)).setSmallImage(small).setTapAction(tap).build()
        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(mono(c, res, look), desc).setTapAction(tap).build()
        ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(small ?: (if (color != null) colour(c, look, res) else neutralSmall(c, res, null, NeutralImage.WHITE)!!), desc).setTapAction(tap).build()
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
        return buildDeviceData(this, request.complicationType, phone.withReach(reachable), "Phone", ComplicationSource.PHONE)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.PHONE, 82, "Phone", ChargeState.CHARGING), "Phone", ComplicationSource.PHONE)
}

/** The watch's own battery, measured on the watch, so always live. */
class WatchComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val watch = WearState.watchState(this) ?: return NoDataComplicationData()
        return buildDeviceData(this, request.complicationType, watch, "Watch", ComplicationSource.WATCH)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.WATCH, 100, "Watch"), "Watch", ComplicationSource.WATCH)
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
 * The combined complication's data. Text keeps the U+FEFF prefix. Analog M4 (the face this slot is for) never reads the monochromatic image on
 * that branch: it draws its own SMALL_IMAGE_AMBIENT (the watch) and SMALL_IMAGE (the phone) inline images, multiplied by its theme colour,
 * and falls back to its own white glyphs when a slot has no SmallImage; it also keeps drawing the last SmallImage it was given when later data
 * has none. So the combined complication sends a SmallImage in EVERY state ([COMBINED_NEUTRAL_IMAGE]): the plain glyph as a white bitmap
 * when neutral (theme colour x white = the face's colour), the green or red full-colour bitmap while charging or critical (hue kept). The
 * phone's glyph is in the image, the watch's in its AMBIENT image (unchanged: the slot Analog M4 reads for the watch icon). The
 * monochromatic image carries the same glyphs and tints for faces that read it. Tapping opens the watch app.
 */
internal fun buildCombined(c: Context, phone: BatteryState, watch: BatteryState?, style: GlyphStyle, now: Long, neutral: NeutralImage = COMBINED_NEUTRAL_IMAGE): ComplicationData {
    val stale = DisplayRules.isStale(phone, now)
    val body = if (stale) "\uFEFF${phone.level}% ${DisplayRules.shortAge(DisplayRules.ageMs(phone, now))}" else "\uFEFF${phone.level}%"
    val phoneRes = stateIconRes(phone, now, style)
    val watchRes = watch?.let { stateIconRes(it, now, style) } ?: R.drawable.ic_bs_watch
    val phoneLook = lookOf(phone, now)
    val watchLook = watch?.let { lookOf(it, now) } ?: ComplicationLook.State.NORMAL
    val desc = "Phone ${phone.level}%${ComplicationLook.spoken(phoneLook, phone.level)}" +
        (watch?.let { ", watch ${it.level}%${ComplicationLook.spoken(watchLook, it.level)}" } ?: "")
    val small = if (neutral == NeutralImage.NEVER) {
        null
    } else if (ComplicationLook.ownsColour(phoneLook) || ComplicationLook.ownsColour(watchLook)) {
        colour(c, phoneLook, phoneRes, Icon.createWithBitmap(lookBitmap(c, watchLook, watchRes)))
    } else {
        neutralSmall(c, phoneRes, Icon.createWithBitmap(lookBitmap(c, watchLook, watchRes)), neutral)
    }
    return LongTextComplicationData.Builder(text(body), text(desc))
        .setTitle(text(phone.name))
        .setMonochromaticImage(mono(c, phoneRes, phoneLook, monoIcon(c, watchRes, watchLook)))
        .setSmallImage(small)
        .setTapAction(ComplicationTap.openApp(c, ComplicationSource.COMBINED, ComplicationType.LONG_TEXT))
        .build()
}

/** The lowest connected accessory: its icon, level, and type as title. */
class LowestComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val now = System.currentTimeMillis()
        val lowest = WearState.devices(this).filter { !DisplayRules.isStale(it, now) }.minByOrNull { it.level }
            ?: return NoDataComplicationData()
        return buildDeviceData(this, request.complicationType, lowest, lowest.kind.name.lowercase(), ComplicationSource.LOWEST)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.CONTROLLER, 12, "Controller"), "controller", ComplicationSource.LOWEST)
}
