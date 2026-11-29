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
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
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
}

private fun text(s: String): ComplicationText = PlainComplicationText.Builder(s).build()

/** "1h"-style age that keeps counting on the watch with no further pushes. */
private fun ageText(state: BatteryState): ComplicationText =
    TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountUpTimeReference(Instant.ofEpochMilli(state.timestampMs)))
        .build()

/** Applies "not connected" to the phone reading: a reading is live only while the phone is reachable. */
internal fun BatteryState.withReach(reachable: Boolean): BatteryState = if (reachable) this else copy(connected = false)

internal fun stateColor(s: BatteryState, now: Long): Int = when (DisplayRules.family(s, now)) {
    DisplayRules.Family.PHONE -> WearColors.phone
    DisplayRules.Family.ACCESSORY -> WearColors.accessory
    DisplayRules.Family.LOW -> WearColors.low
    DisplayRules.Family.STALE -> WearColors.stale
}

/** The device's state icon: charging/low/not-connected variants (DESIGN.md "State lives in the icon"). */
internal fun stateIconRes(s: BatteryState, now: Long): Int {
    val stale = DisplayRules.isStale(s, now)
    return when {
        s.kind == DeviceKind.PHONE && stale -> R.drawable.ic_bs_phoneoff
        s.kind == DeviceKind.WATCH && stale -> R.drawable.ic_bs_watchoff
        DisplayRules.displayCharging(s, now) -> R.drawable.ic_bs_bolt
        !stale && s.level <= DisplayRules.DEFAULT_LOW_LEVEL -> R.drawable.ic_bs_low
        stale -> R.drawable.ic_bs_unlinked
        else -> when (s.kind) {
            DeviceKind.PHONE -> R.drawable.ic_bs_phone
            DeviceKind.WATCH -> R.drawable.ic_bs_watch
            DeviceKind.EARBUDS -> R.drawable.ic_bs_buds
            DeviceKind.HEADPHONES -> R.drawable.ic_bs_headphones
            DeviceKind.SPEAKER -> R.drawable.ic_bs_speaker
            DeviceKind.CAR -> R.drawable.ic_bs_car
            DeviceKind.CONTROLLER -> R.drawable.ic_bs_controller
            DeviceKind.STYLUS -> R.drawable.ic_bs_stylus
            DeviceKind.OTHER -> R.drawable.ic_bs_bluetooth
            DeviceKind.LAPTOP -> R.drawable.ic_bs_laptop
        }
    }
}

private fun mono(c: Context, s: BatteryState, now: Long, ambient: Int? = null): MonochromaticImage =
    MonochromaticImage.Builder(Icon.createWithResource(c, stateIconRes(s, now)).setTint(stateColor(s, now)))
        .apply { ambient?.let { setAmbientImage(Icon.createWithResource(c, it)) } }
        .build()

/** Builds RANGED / SHORT / LONG / MONO data for one device's reading. */
internal fun buildDeviceData(c: Context, type: ComplicationType, s: BatteryState, title: String): ComplicationData? {
    val now = System.currentTimeMillis()
    val stale = DisplayRules.isStale(s, now)
    val desc = text(buildString {
        append("${s.name} ${s.level}%")
        append(com.rehansyed.batterysync.shared.ChargeDisplay.spoken(com.rehansyed.batterysync.shared.ChargeDisplay.of(s, now)))
        if (stale) append(", not connected")
    })
    val levelText = text("${s.level}%")
    return when (type) {
        ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(s.level.toFloat(), 0f, 100f, desc)
            .setText(text("${s.level}"))
            .setMonochromaticImage(mono(c, s, now))
            .setColorRamp(ColorRamp(intArrayOf(stateColor(s, now)), false))
            .apply { if (stale) setTitle(ageText(s)) }
            .build()
        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(levelText, desc)
            .setMonochromaticImage(mono(c, s, now))
            .setTitle(if (stale) ageText(s) else text(title))
            .build()
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            if (stale) text("${s.level}% · ${DisplayRules.shortAge(DisplayRules.ageMs(s, now))} ago") else text(s.nextPrediction?.let { "${s.level}% · $it" } ?: "${s.level}%"),
            desc,
        ).setTitle(text(s.name)).setMonochromaticImage(mono(c, s, now)).build()
        ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(mono(c, s, now), desc).build()
        else -> null
    }
}

private fun sample(kind: DeviceKind, level: Int, name: String) = BatteryState(
    deviceId = kind.name.lowercase(), name = name, kind = kind, level = level,
    chargeState = ChargeState.DISCHARGING, timestampMs = System.currentTimeMillis(),
)

/** Phone battery: RANGED_VALUE, SHORT_TEXT, LONG_TEXT, MONOCHROMATIC_IMAGE. */
class PhoneComplicationService : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val phone = WearState.phone(this) ?: return NoDataComplicationData()
        val reachable = WearState.phoneReachable(this)
        return buildDeviceData(this, request.complicationType, phone.withReach(reachable), "Phone")
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildDeviceData(this, type, sample(DeviceKind.PHONE, 82, "Phone"), "Phone")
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
        return combined(this, phone, watch)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        if (type == ComplicationType.LONG_TEXT) combined(this, sample(DeviceKind.PHONE, 82, "Phone"), sample(DeviceKind.WATCH, 100, "Watch")) else null

    private fun combined(c: Context, phone: BatteryState, watch: BatteryState?): ComplicationData {
        val now = System.currentTimeMillis()
        val stale = DisplayRules.isStale(phone, now)
        val body = if (stale) "\uFEFF${phone.level}% ${DisplayRules.shortAge(DisplayRules.ageMs(phone, now))}" else "\uFEFF${phone.level}%"
        val watchIcon = watch?.let { stateIconRes(it, now) } ?: R.drawable.ic_bs_watch
        val phoneIcon = Icon.createWithResource(c, stateIconRes(phone, now))
        return LongTextComplicationData.Builder(text(body), text("Phone ${phone.level}%" + (watch?.let { ", watch ${it.level}%" } ?: "")))
            .setTitle(text(phone.name))
            .setMonochromaticImage(MonochromaticImage.Builder(phoneIcon).setAmbientImage(Icon.createWithResource(c, watchIcon)).build())
            .setSmallImage(SmallImage.Builder(phoneIcon, SmallImageType.ICON).setAmbientImage(Icon.createWithResource(c, watchIcon)).build())
            .build()
    }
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
