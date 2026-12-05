package com.rehansyed.batterysync.widget

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Parcel
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.CurrentUnit
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.WidgetRows
import androidx.compose.ui.graphics.toArgb
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The v0.1.10 widget: text drawn as Archivo bitmaps, the 16dp data-path chip, the charging line under the percentage on the
 * 4x1 and 2x1, and each device in the app's colour family. Native graphics, so fonts are measured and drawn for real.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetRedesignTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val now = 1_700_000_000_000L

    @Before fun clean() = WidgetTextImages.clear()
    @After fun after() = WidgetTextImages.clear()

    private fun withConfig(fontScale: Float = 1f, night: Boolean = false): Context {
        val cfg = Configuration(app.resources.configuration)
        cfg.fontScale = fontScale
        cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        return app.createConfigurationContext(cfg)
    }

    private fun state(id: String, kind: DeviceKind, level: Int, charge: ChargeState = ChargeState.DISCHARGING, currentMa: Int? = null, voltageMv: Int? = null) =
        BatteryState(deviceId = id, name = id, kind = kind, level = level, chargeState = charge, connected = true, timestampMs = now, currentMa = currentMa, voltageMv = voltageMv)

    private val phone = state("phone", DeviceKind.PHONE, 45)
    private val watch = state("watch", DeviceKind.WATCH, 72)
    private val buds = state("buds", DeviceKind.EARBUDS, 60)

    private fun apply(rv: RemoteViews, ctx: Context = app): View = rv.apply(ctx, FrameLayout(ctx))

    private fun <T : View> all(v: View, id: Int, out: MutableList<T> = mutableListOf()): List<T> {
        @Suppress("UNCHECKED_CAST") if (v.id == id) out += v as T
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), id, out)
        return out
    }

    private fun render(kind: WidgetKind, states: List<BatteryState>, ctx: Context = app, rowPills: Int? = null, units: DisplayUnits = DisplayUnits(), widthDp: Int = 300) =
        WidgetRenderer.render(ctx, kind, states, now = now, widthDp = widthDp, forceRowPills = rowPills, units = units)

    // --- Text bitmaps ---

    @Test fun archivoLoadsWithItsAxes() {
        val pct = WidgetTextImages.typeface(app, WidgetTextStyle.PERCENT)
        assertNotNull("Archivo did not load", pct)
        // wdth 104 is wider than wdth 100 at the same weight: the axes reach the drawn text.
        val size = WidgetTextImages.spToPx(app, 16f)
        val wide = WidgetTextImages.measure(app, "100%", WidgetTextStyle.PERCENT, size)
        val normal = WidgetTextImages.measure(app, "100%", WidgetTextStyle.CURRENT, size)
        assertTrue("wdth 104 ($wide) is not wider than wdth 100 ($normal)", wide > normal)
        // And weight 600 is heavier (wider) than 400.
        assertTrue(WidgetTextImages.measure(app, "Pixel Watch", WidgetTextStyle.NAME, size) > WidgetTextImages.measure(app, "Pixel Watch", WidgetTextStyle.LINE, size))
    }

    @Test fun aTextBitmapIsAnAlphaMaskAtTheScreensDensity() {
        val b = WidgetTextImages.bitmap(app, "58%", WidgetTextStyle.PERCENT, WidgetTextImages.spToPx(app, 16f))!!
        assertEquals(Bitmap.Config.ALPHA_8, b.config)
        assertEquals(app.resources.displayMetrics.densityDpi, b.density)
        // Something was drawn.
        var inked = 0
        for (x in 0 until b.width) for (y in 0 until b.height) if (b.getPixel(x, y) ushr 24 != 0) inked++
        assertTrue("nothing drawn", inked > 0)
    }

    @Test fun theBitmapGrowsWithTheFontScale() {
        val small = WidgetTextImages.bitmap(withConfig(1f), "58%", WidgetTextStyle.PERCENT, WidgetTextImages.spToPx(withConfig(1f), 16f))!!
        val large = WidgetTextImages.bitmap(withConfig(1.5f), "58%", WidgetTextStyle.PERCENT, WidgetTextImages.spToPx(withConfig(1.5f), 16f))!!
        assertTrue("${large.height} vs ${small.height}", large.height > small.height * 1.2f)
        assertTrue(large.width > small.width)
    }

    @Test fun bitmapsAreCachedPerTextAndStyle() {
        val size = WidgetTextImages.spToPx(app, 16f)
        val a = WidgetTextImages.bitmap(app, "58%", WidgetTextStyle.PERCENT, size)
        assertSame(a, WidgetTextImages.bitmap(app, "58%", WidgetTextStyle.PERCENT, size))
        assertNotSame(a, WidgetTextImages.bitmap(app, "59%", WidgetTextStyle.PERCENT, size))
        assertNotSame(a, WidgetTextImages.bitmap(app, "58%", WidgetTextStyle.CURRENT, size))
        assertEquals(3, WidgetTextImages.cachedCount)
        // A redraw of the same widget draws nothing new.
        render(WidgetKind.ROW, listOf(phone, watch), rowPills = 2)
        val after = WidgetTextImages.cachedCount
        render(WidgetKind.ROW, listOf(phone, watch), rowPills = 2)
        assertEquals(after, WidgetTextImages.cachedCount)
    }

    @Test fun aLongNameIsEllipsizedToItsRoom() {
        val size = WidgetTextImages.spToPx(app, 13f)
        val name = "Pixel Buds Pro 2 with a really long user-set name"
        val full = WidgetTextImages.bitmap(app, name, WidgetTextStyle.NAME, size)!!
        val cut = WidgetTextImages.bitmap(app, name, WidgetTextStyle.NAME, size, maxWidthPx = 200)!!
        assertTrue("cut ${cut.width} full ${full.width}", cut.width < full.width)
        // The room plus the bitmap's 1px antialiasing margin each side (and a pixel of measuring slack).
        assertTrue("cut ${cut.width}", cut.width <= 200 + 3)
    }

    @Test fun theWidgetDrawsItsTextAsBitmapsAndKeepsOneDescription() {
        val view = apply(render(WidgetKind.ROW, listOf(phone, watch), rowPills = 2))
        val imgs = all<ImageView>(view, R.id.wp_pct_img)
        assertEquals(2, imgs.size)
        assertTrue(imgs.all { it.visibility == View.VISIBLE && it.drawable != null })
        // The TextViews are the fallback: hidden, still holding the text.
        val texts = all<TextView>(view, R.id.wp_pct)
        assertTrue(texts.all { it.visibility == View.GONE })
        assertEquals(setOf("45%", "72%"), texts.map { it.text.toString() }.toSet())
        // One description on the root, naming both values; the images are not read on their own.
        val desc = view.findViewById<View>(R.id.widget_root).contentDescription.toString()
        assertTrue(desc, desc.contains("45%") && desc.contains("72%"))
        assertTrue(imgs.all { it.importantForAccessibility == View.IMPORTANT_FOR_ACCESSIBILITY_NO })
    }

    @Test fun everySizeDrawsItsPercentageAsABitmap() {
        for (kind in WidgetKind.entries) {
            val view = apply(render(kind, listOf(phone, watch, buds)))
            val imgs = all<ImageView>(view, R.id.wp_pct_img).filter { it.visibility == View.VISIBLE }
            assertTrue("$kind draws no percentage bitmap", imgs.isNotEmpty())
        }
    }

    @Test fun anUpdateStaysWellUnderTheBinderLimit() {
        val many = listOf(phone.copy(chargeState = ChargeState.CHARGING, currentMa = 1234), watch, buds, state("pad", DeviceKind.CONTROLLER, 22), state("hp", DeviceKind.HEADPHONES, 80))
        for (kind in WidgetKind.entries) {
            val rv = render(kind, many, ctx = withConfig(2f))
            val p = Parcel.obtain()
            try {
                rv.writeToParcel(p, 0)
                assertTrue("$kind update is ${p.dataSize()} bytes", p.dataSize() < WidgetRenderer.BITMAP_BUDGET_BYTES + 200_000)
            } finally { p.recycle() }
        }
    }

    // --- The chip ---

    private fun visibleChips(view: View) = all<View>(view, R.id.wp_chip).filter { it.visibility == View.VISIBLE }

    @Test fun everyCornerSizeDrawsTheChipForTheWatchButNotTheHostPhone() {
        // The row, the 2x1 and the 2x2 put the glyph in the corner; the squares in their top row.
        for (kind in listOf(WidgetKind.ROW, WidgetKind.SMALL, WidgetKind.GRID, WidgetKind.PAIR)) {
            val view = apply(render(kind, listOf(phone, watch), widthDp = 400, rowPills = if (kind == WidgetKind.ROW) 2 else null))
            assertEquals("$kind: the watch has one chip, the phone none", 1, visibleChips(view).size)
        }
        // A phone alone has no chip on any size.
        for (kind in WidgetKind.entries) assertEquals("$kind", 0, visibleChips(apply(render(kind, listOf(phone), widthDp = 400))).size)
    }

    @Test fun theChipIsTheContentColourWithTheGlyphInTheTrackColour() {
        val view = apply(render(WidgetKind.ROW, listOf(phone, watch), rowPills = 2))
        val chip = visibleChips(view).single()
        val bg = chip.findViewById<ImageView>(R.id.wp_chip_bg)
        val glyph = chip.findViewById<ImageView>(R.id.wp_corner)
        assertEquals(PorterDuffColorFilter(app.getColor(R.color.widget_direct_on), PorterDuff.Mode.SRC_ATOP), bg.colorFilter)
        assertEquals(PorterDuffColorFilter(app.getColor(R.color.widget_direct_track), PorterDuff.Mode.SRC_ATOP), glyph.colorFilter)
        assertNotNull(glyph.drawable)
    }

    @Test fun theCardsWithASecondLineKeepTheLeadingGlyphAndHaveNoChip() {
        for (kind in listOf(WidgetKind.WIDE, WidgetKind.TALL)) {
            val view = apply(render(kind, listOf(phone, watch)))
            assertEquals("$kind", 0, visibleChips(view).size)
            assertTrue("$kind", all<ImageView>(view, R.id.wp_line_src).any { it.visibility == View.VISIBLE })
        }
    }

    // --- The charging line ---

    private fun chargeLines(view: View): List<String> =
        all<ImageView>(view, R.id.wp_chg_img).filter { it.visibility == View.VISIBLE }.map { img ->
            (img.parent as ViewGroup).findViewById<TextView>(R.id.wp_chg).text.toString()
        }

    private val chargingPhone = phone.copy(chargeState = ChargeState.CHARGING, currentMa = 1234, voltageMv = 4_000)
    private val chargingWatch = watch.copy(chargeState = ChargeState.CHARGING, currentMa = 410)

    @Test fun theRowAndTheSmallCellShowTheChargingCurrentUnderThePercentage() {
        assertEquals(setOf("+1.2 A", "+410 mA"), chargeLines(apply(render(WidgetKind.ROW, listOf(chargingPhone, chargingWatch), rowPills = 4))).toSet())
        // The 2x1 leaves the phone out when another device is there (phone "when room"): each on its own.
        assertEquals(listOf("+410 mA"), chargeLines(apply(render(WidgetKind.SMALL, listOf(chargingPhone, chargingWatch)))))
        assertEquals(listOf("+1.2 A"), chargeLines(apply(render(WidgetKind.SMALL, listOf(chargingPhone)))))
    }

    @Test fun fiveSlotsUseTheShortForm() {
        assertEquals(setOf("1.2 A", "410 mA"), chargeLines(apply(render(WidgetKind.ROW, listOf(chargingPhone, chargingWatch, buds), rowPills = 5))).toSet())
    }

    @Test fun wattsFollowTheUnitSetting() {
        val w = DisplayUnits(current = CurrentUnit.WATT)
        assertEquals(listOf("+4.9 W"), chargeLines(apply(render(WidgetKind.ROW, listOf(chargingPhone), rowPills = 3, units = w))))
    }

    @Test fun noLineWithoutARealCurrentOrForOtherDevices() {
        val budsCharging = buds.copy(chargeState = ChargeState.CHARGING, currentMa = 300, drainPctPerHour = -30.0)
        val phoneNoCurrent = phone.copy(chargeState = ChargeState.CHARGING, currentMa = null, drainPctPerHour = 25.0)
        assertEquals(emptyList<String>(), chargeLines(apply(render(WidgetKind.ROW, listOf(phoneNoCurrent, budsCharging), rowPills = 3))))
        // Not charging: no line.
        assertEquals(emptyList<String>(), chargeLines(apply(render(WidgetKind.ROW, listOf(phone.copy(currentMa = -500), watch), rowPills = 3))))
    }

    @Test fun theLargerSizesKeepTheirOwnCurrentAndHaveNoChargingLine() {
        for (kind in listOf(WidgetKind.GRID, WidgetKind.WIDE, WidgetKind.TALL, WidgetKind.HERO, WidgetKind.ONE, WidgetKind.PAIR)) {
            assertEquals("$kind", emptyList<String>(), chargeLines(apply(render(kind, listOf(chargingPhone, chargingWatch)))))
        }
    }

    @Test fun theDescriptionSpeaksTheChargingLineInFull() {
        val view = apply(render(WidgetKind.ROW, listOf(chargingPhone, chargingWatch, buds), rowPills = 5))
        val desc = view.findViewById<View>(R.id.widget_root).contentDescription.toString()
        assertTrue(desc, desc.contains("+1.2 A") && desc.contains("+410 mA"))
    }

    // --- Colours ---

    @Test fun eachDeviceDrawsInTheAppsFamily() {
        val low = state("low", DeviceKind.WATCH, 8)
        val rows = WidgetRows.build(listOf(phone, watch, buds, low), now)
        assertEquals(DisplayRules.Family.SELF, rows.first { it.deviceId == "phone" }.family)
        assertEquals(DisplayRules.Family.DIRECT, rows.first { it.deviceId == "watch" }.family)
        assertEquals(DisplayRules.Family.DIRECT, rows.first { it.deviceId == "buds" }.family)
        assertEquals(DisplayRules.Family.LOW, rows.first { it.deviceId == "low" }.family)
        // The percentage bitmap is tinted with its family's content colour: phone accent1, accessory accent3, low the error tones.
        val view = apply(render(WidgetKind.ROW, listOf(phone, watch, low), rowPills = 3))
        val tints = all<ImageView>(view, R.id.wp_pct_img).associate { img ->
            (img.parent as ViewGroup).findViewById<TextView>(R.id.wp_pct).text.toString() to img.colorFilter
        }
        fun tint(color: Int) = PorterDuffColorFilter(app.getColor(color), PorterDuff.Mode.SRC_ATOP)
        assertEquals(mapOf("45%" to tint(R.color.widget_self_on), "72%" to tint(R.color.widget_direct_on), "8%" to tint(R.color.widget_low_on)), tints)
    }

    @Test fun theWidgetTonesAreTheAppsFixedLevelTones() {
        // DESIGN.md "Battery families", Theme.kt batteryColors: the same fixed blue / purple / teal / grey tones on every Android version.
        fun argb(c: androidx.compose.ui.graphics.Color) = c.toArgb()
        val light = withConfig(night = false)
        val dark = withConfig(night = true)
        val expectLight = mapOf(
            R.color.widget_self_fill to com.rehansyed.batterysync.ui.theme.BrandLightBattery.self.fill,
            R.color.widget_self_on to com.rehansyed.batterysync.ui.theme.BrandLightBattery.self.content,
            R.color.widget_direct_fill to com.rehansyed.batterysync.ui.theme.BrandLightBattery.direct.fill,
            R.color.widget_relayed_fill to com.rehansyed.batterysync.ui.theme.BrandLightBattery.relayed.fill,
            R.color.widget_relayed_track to com.rehansyed.batterysync.ui.theme.BrandLightBattery.relayed.track,
            R.color.widget_stale_fill to com.rehansyed.batterysync.ui.theme.BrandLightBattery.stale.fill,
        )
        for ((w, c) in expectLight) assertEquals(light.resources.getResourceEntryName(w), argb(c), light.getColor(w))
        val expectDark = mapOf(
            R.color.widget_self_fill to com.rehansyed.batterysync.ui.theme.BrandDarkBattery.self.fill,
            R.color.widget_self_track to com.rehansyed.batterysync.ui.theme.BrandDarkBattery.self.track,
            R.color.widget_direct_on to com.rehansyed.batterysync.ui.theme.BrandDarkBattery.direct.content,
            R.color.widget_relayed_fill to com.rehansyed.batterysync.ui.theme.BrandDarkBattery.relayed.fill,
        )
        for ((w, c) in expectDark) assertEquals(dark.resources.getResourceEntryName(w), argb(c), dark.getColor(w))
    }

    @Test fun darkModeTintsWithTheDarkTones() {
        val night = withConfig(night = true)
        val view = apply(render(WidgetKind.ROW, listOf(phone), ctx = night, rowPills = 1), night)
        val tint = all<ImageView>(view, R.id.wp_pct_img).single().colorFilter
        assertEquals(PorterDuffColorFilter(night.getColor(R.color.widget_self_on), PorterDuff.Mode.SRC_ATOP), tint)
        assertFalse(night.getColor(R.color.widget_self_on) == app.getColor(R.color.widget_self_on))
    }
}
