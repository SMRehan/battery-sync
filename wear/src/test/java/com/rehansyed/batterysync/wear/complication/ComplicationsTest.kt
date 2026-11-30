package com.rehansyed.batterysync.wear.complication

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.data.PlainComplicationText
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.ComplicationLook.State
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.wear.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class ComplicationsTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val now = 1_800_000_000_000L

    private fun st(kind: DeviceKind, level: Int, charge: ChargeState, connected: Boolean = true, ageMs: Long = 0) =
        BatteryState(deviceId = kind.name, name = kind.name.lowercase(), kind = kind, level = level, chargeState = charge, connected = connected, timestampMs = now - ageMs)

    private fun device(look: State, kind: DeviceKind = DeviceKind.PHONE): BatteryState = when (look) {
        State.NORMAL -> st(kind, 60, ChargeState.DISCHARGING)
        State.CHARGING -> st(kind, 60, ChargeState.CHARGING)
        State.FULL -> st(kind, 100, ChargeState.CHARGING)
        State.LOW -> st(kind, 12, ChargeState.DISCHARGING)
        State.CRITICAL -> st(kind, 4, ChargeState.DISCHARGING)
    }

    private fun build(type: ComplicationType, s: BatteryState, style: GlyphStyle) = buildDeviceData(c, type, s, "Phone", style, now)
    private fun title(d: ComplicationData?): String? = when (d) {
        is ShortTextComplicationData -> d.title
        is RangedValueComplicationData -> d.title
        else -> error("no title on $d")
    }?.getTextAt(c.resources, java.time.Instant.ofEpochMilli(now))?.toString()

    private fun descOf(d: ComplicationData?): String = when (d) {
        is RangedValueComplicationData -> d.contentDescription
        is ShortTextComplicationData -> d.contentDescription
        is LongTextComplicationData -> d.contentDescription
        is MonochromaticImageComplicationData -> d.contentDescription
        is SmallImageComplicationData -> d.contentDescription
        else -> error("no description on $d")
    }!!.getTextAt(c.resources, java.time.Instant.EPOCH).toString()

    private fun expectedWord(look: State) = mapOf(State.CHARGING to "CHG", State.FULL to "FULL", State.LOW to "LOW", State.CRITICAL to "LOW!")[look]

    private val types = listOf(
        ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT, ComplicationType.LONG_TEXT,
        ComplicationType.MONOCHROMATIC_IMAGE, ComplicationType.SMALL_IMAGE,
    )

    @Test fun iconResourceForEveryStateKindAndStyle() {
        assertEquals(R.drawable.ic_bs_phone, ComplicationIcons.glyph(DeviceKind.PHONE, State.NORMAL, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_phone_chg_a, ComplicationIcons.glyph(DeviceKind.PHONE, State.CHARGING, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_phone_chg_b, ComplicationIcons.glyph(DeviceKind.PHONE, State.CHARGING, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_phone_full_a, ComplicationIcons.glyph(DeviceKind.PHONE, State.FULL, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_phone_full_b, ComplicationIcons.glyph(DeviceKind.PHONE, State.FULL, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_phone_low, ComplicationIcons.glyph(DeviceKind.PHONE, State.LOW, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_phone_crit, ComplicationIcons.glyph(DeviceKind.PHONE, State.CRITICAL, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_watch_chg_a, ComplicationIcons.glyph(DeviceKind.WATCH, State.CHARGING, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_buds_full_b, ComplicationIcons.glyph(DeviceKind.EARBUDS, State.FULL, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_laptop_chg_a, ComplicationIcons.glyph(DeviceKind.LAPTOP, State.CHARGING, GlyphStyle.INSIDE))
        // Kinds without their own silhouette use the generic one in style A and their own outline in style B.
        assertEquals(R.drawable.ic_cs_generic_chg_a, ComplicationIcons.glyph(DeviceKind.CONTROLLER, State.CHARGING, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_controller_chg_b, ComplicationIcons.glyph(DeviceKind.CONTROLLER, State.CHARGING, GlyphStyle.LEFT))
        // Every kind x state x style resolves (no missing table entry).
        for (k in DeviceKind.entries) for (s in State.entries) for (g in GlyphStyle.entries) assertTrue(ComplicationIcons.glyph(k, s, g) != 0)
    }

    @Test fun colourByOwnState() {
        assertEquals(WearColors.charging, stateColor(device(State.CHARGING), now))
        assertEquals(WearColors.lowAmber, stateColor(device(State.LOW), now))
        assertEquals(WearColors.critical, stateColor(device(State.CRITICAL), now))
        assertEquals(WearColors.phone, stateColor(device(State.FULL), now))
        assertEquals(WearColors.phone, stateColor(device(State.NORMAL), now))
        assertEquals(WearColors.accessory, stateColor(device(State.FULL, DeviceKind.WATCH), now))
        assertEquals(WearColors.stale, stateColor(st(DeviceKind.PHONE, 50, ChargeState.DISCHARGING, connected = false), now))
    }

    @Test fun everyStateTypeAndStyle() {
        for (look in State.entries) for (style in GlyphStyle.entries) for (type in types) {
            val s = device(look)
            val d = build(type, s, style)
            val res = ComplicationIcons.glyph(DeviceKind.PHONE, look, style)
            val tag = "$look $type $style"
            assertEquals(tag, res, stateIconRes(s, now, style))
            when (d) {
                is RangedValueComplicationData -> {
                    assertEquals(tag, "${s.level}%", (d.text as PlainComplicationText).getTextAt(c.resources, java.time.Instant.EPOCH).toString())
                    assertEquals(tag, expectedWord(look), title(d))
                    assertEquals(tag, listOf(stateColor(s, now)), d.colorRamp!!.colors.toList())
                    assertNotNull(tag, d.monochromaticImage)
                    assertEquals(tag, SmallImageType.ICON, d.smallImage!!.type)
                    assertEquals(tag, res, d.monochromaticImage!!.image.resId)
                }
                is ShortTextComplicationData -> {
                    assertEquals(tag, "${s.level}%", d.text.getTextAt(c.resources, java.time.Instant.EPOCH).toString())
                    assertEquals(tag, expectedWord(look) ?: "Phone", title(d))
                    assertEquals(tag, res, d.monochromaticImage!!.image.resId)
                    assertEquals(tag, SmallImageType.ICON, d.smallImage!!.type)
                }
                is LongTextComplicationData -> {
                    assertEquals(res, d.monochromaticImage!!.image.resId)
                    assertNotNull(tag, d.smallImage)
                }
                is MonochromaticImageComplicationData -> assertEquals(tag, res, d.monochromaticImage.image.resId)
                is SmallImageComplicationData -> assertEquals(tag, SmallImageType.ICON, d.smallImage.type)
                else -> error("$tag: $d")
            }
            assertTrue(tag, descOf(d).startsWith("phone ${s.level}%"))
        }
    }

    @Test fun descriptionSaysTheState() {
        fun desc(l: State) = descOf(build(ComplicationType.SHORT_TEXT, device(l), GlyphStyle.INSIDE))
        assertEquals("phone 12%, low", desc(State.LOW))
        assertEquals("phone 4%, critically low", desc(State.CRITICAL))
        assertEquals("phone 60%, charging", desc(State.CHARGING))
        assertEquals("phone 100%, full, on charger", desc(State.FULL))
    }

    @Test fun staleAndNotConnectedAreUnchanged() {
        val away = st(DeviceKind.PHONE, 12, ChargeState.CHARGING, connected = false, ageMs = 3_600_000)
        for (style in GlyphStyle.entries) {
            assertEquals(R.drawable.ic_bs_phoneoff, stateIconRes(away, now, style))
            val d = build(ComplicationType.SHORT_TEXT, away, style) as ShortTextComplicationData
            assertEquals(R.drawable.ic_bs_phoneoff, d.monochromaticImage!!.image.resId)
            assertTrue(descOf(d).endsWith(", not connected"))
            assertEquals("1h", title(d))
        }
        assertEquals(R.drawable.ic_bs_watchoff, stateIconRes(st(DeviceKind.WATCH, 50, ChargeState.DISCHARGING, connected = false), now, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_bs_unlinked, stateIconRes(st(DeviceKind.CONTROLLER, 50, ChargeState.DISCHARGING, connected = false), now, GlyphStyle.INSIDE))
    }

    @Test fun combinedKeepsPrefixAndWatchIconInAmbient() {
        for (style in GlyphStyle.entries) for (pl in State.entries) for (wl in State.entries) {
            val d = buildCombined(c, device(pl), device(wl, DeviceKind.WATCH), style, now) as LongTextComplicationData
            val tag = "$pl $wl $style"
            assertEquals(tag, "﻿${device(pl).level}%", d.text.getTextAt(c.resources, java.time.Instant.EPOCH).toString())
            assertEquals(tag, ComplicationIcons.glyph(DeviceKind.PHONE, pl, style), d.monochromaticImage!!.image.resId)
            assertEquals(tag, ComplicationIcons.glyph(DeviceKind.WATCH, wl, style), d.monochromaticImage!!.ambientImage!!.resId)
            assertEquals(tag, SmallImageType.ICON, d.smallImage!!.type)
            assertNotNull(tag, d.smallImage!!.ambientImage)
        }
        val noWatch = buildCombined(c, device(State.NORMAL), null, GlyphStyle.INSIDE, now) as LongTextComplicationData
        assertEquals(R.drawable.ic_bs_watch, noWatch.monochromaticImage!!.ambientImage!!.resId)
        val away = buildCombined(c, st(DeviceKind.PHONE, 50, ChargeState.DISCHARGING, connected = false, ageMs = 3_600_000), device(State.NORMAL, DeviceKind.WATCH), GlyphStyle.INSIDE, now) as LongTextComplicationData
        assertEquals("﻿50% 1h", away.text.getTextAt(c.resources, java.time.Instant.EPOCH).toString())
        assertEquals(R.drawable.ic_bs_phoneoff, away.monochromaticImage!!.image.resId)
    }

    @Test fun styleIsSavedAndDefaultsToInside() {
        assertEquals(GlyphStyle.INSIDE, ComplicationStyle.get(c))
        c.getSharedPreferences("complication-style", Context.MODE_PRIVATE).edit().putString("glyph", "b").commit()
        assertEquals(GlyphStyle.LEFT, ComplicationStyle.get(c))
    }

    @Test fun colourBitmapIsDrawn() {
        val bmp = ColourIcons.bitmap(c, R.drawable.ic_cs_phone_chg_a, WearColors.charging)
        assertEquals(ColourIcons.SIZE, bmp.width)
    }
}
