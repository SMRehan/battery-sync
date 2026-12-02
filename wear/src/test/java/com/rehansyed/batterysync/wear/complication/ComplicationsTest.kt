package com.rehansyed.batterysync.wear.complication

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import androidx.test.core.app.ApplicationProvider
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.ComplicationLook.State
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.GlyphStyle
import com.rehansyed.batterysync.wear.MainActivity
import com.rehansyed.batterysync.wear.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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

    /** A not-connected reading an hour old: drawn with the not-connected glyph and no look of its own. */
    private fun away(kind: DeviceKind = DeviceKind.PHONE) = st(kind, 12, ChargeState.CHARGING, connected = false, ageMs = 3_600_000)

    /** The device complications and the kind each one shows in these tests (lowest: an accessory). */
    private val sources = listOf(
        ComplicationSource.PHONE to DeviceKind.PHONE,
        ComplicationSource.WATCH to DeviceKind.WATCH,
        ComplicationSource.LOWEST to DeviceKind.CONTROLLER,
    )

    private fun build(type: ComplicationType, s: BatteryState, style: GlyphStyle, source: ComplicationSource = ComplicationSource.PHONE) =
        buildDeviceData(c, type, s, "Phone", source, style, now)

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

    private fun monoOf(d: ComplicationData): Icon? = when (d) {
        is RangedValueComplicationData -> d.monochromaticImage?.image
        is ShortTextComplicationData -> d.monochromaticImage?.image
        is LongTextComplicationData -> d.monochromaticImage?.image
        is MonochromaticImageComplicationData -> d.monochromaticImage.image
        else -> null
    }

    private fun smallOf(d: ComplicationData): SmallImage? = when (d) {
        is RangedValueComplicationData -> d.smallImage
        is ShortTextComplicationData -> d.smallImage
        is LongTextComplicationData -> d.smallImage
        is SmallImageComplicationData -> d.smallImage
        else -> null
    }

    /** The tint set on an Icon (Icon.getTintList is hidden; Robolectric runs the real class). */
    private fun tintOf(i: Icon): Int? =
        (Icon::class.java.getDeclaredMethod("getTintList").invoke(i) as android.content.res.ColorStateList?)?.defaultColor

    private fun tintFor(look: State?): Int? = when (look) {
        State.CHARGING -> WearColors.charging
        State.CRITICAL -> WearColors.critical
        else -> null
    }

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
        assertEquals(R.drawable.ic_cs_phone_crit_a, ComplicationIcons.glyph(DeviceKind.PHONE, State.CRITICAL, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_phone_crit, ComplicationIcons.glyph(DeviceKind.PHONE, State.CRITICAL, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_generic_crit_a, ComplicationIcons.glyph(DeviceKind.MOUSE, State.CRITICAL, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_watch_chg_a, ComplicationIcons.glyph(DeviceKind.WATCH, State.CHARGING, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_buds_full_b, ComplicationIcons.glyph(DeviceKind.EARBUDS, State.FULL, GlyphStyle.LEFT))
        assertEquals(R.drawable.ic_cs_laptop_chg_a, ComplicationIcons.glyph(DeviceKind.LAPTOP, State.CHARGING, GlyphStyle.INSIDE))
        // Kinds without their own silhouette use the generic one in style A and their own outline in style B.
        assertEquals(R.drawable.ic_cs_generic_chg_a, ComplicationIcons.glyph(DeviceKind.CONTROLLER, State.CHARGING, GlyphStyle.INSIDE))
        assertEquals(R.drawable.ic_cs_controller_chg_b, ComplicationIcons.glyph(DeviceKind.CONTROLLER, State.CHARGING, GlyphStyle.LEFT))
        // Every kind x state x style resolves (no missing table entry).
        for (k in DeviceKind.entries) for (s in State.entries) for (g in GlyphStyle.entries) assertTrue(ComplicationIcons.glyph(k, s, g) != 0)
    }

    @Test fun colourOnlyForChargingAndCritical() {
        for (kind in listOf(DeviceKind.PHONE, DeviceKind.WATCH, DeviceKind.CONTROLLER)) {
            assertEquals(WearColors.charging, stateColor(device(State.CHARGING, kind), now))
            assertEquals(WearColors.critical, stateColor(device(State.CRITICAL, kind), now))
            assertNull(stateColor(device(State.NORMAL, kind), now))
            assertNull(stateColor(device(State.LOW, kind), now))
            assertNull(stateColor(device(State.FULL, kind), now))
            assertNull(stateColor(away(kind), now))
        }
        // Not connected but fresh is stale too.
        assertNull(stateColor(st(DeviceKind.PHONE, 4, ChargeState.DISCHARGING, connected = false), now))
    }

    /**
     * Every complication x state x type x style: colour of ours (full-colour image, monochrome tint, arc colour) only when charging
     * (all green) or critical (all red, as v0.1.9 drew it).
     */
    @Test fun everyStateTypeStyleAndComplication() {
        for ((source, kind) in sources) for (look in State.entries + listOf<State?>(null)) for (style in GlyphStyle.entries) for (type in types) {
            val s = look?.let { device(it, kind) } ?: away(kind)
            val d = build(type, s, style, source)!!
            val tag = "$source ${look ?: "STALE"} $type $style"
            val res = stateIconRes(s, now, style)
            if (look != null) assertEquals(tag, ComplicationIcons.glyph(kind, look, style), res)
            val coloured = look == State.CHARGING || look == State.CRITICAL

            // Monochrome image: the state glyph; tinted only while charging (green) or critical (red).
            monoOf(d)?.let { mono ->
                assertEquals(tag, res, mono.resId)
                assertEquals(tag, tintFor(look), tintOf(mono))
            }
            // Full-colour image: only for the coloured looks (SMALL_IMAGE must always carry one: then it is the neutral white one).
            val small = smallOf(d)
            if (type == ComplicationType.MONOCHROMATIC_IMAGE) {
                assertNull(tag, small) // no SmallImage slot
            } else if (type == ComplicationType.SMALL_IMAGE || coloured) {
                assertNotNull(tag, small)
                assertEquals(tag, SmallImageType.ICON, small!!.type)
                assertNotNull(tag, small.ambientImage)
            } else {
                assertNull(tag, small)
            }
            assertNotNull(tag, d.tapAction)

            when (d) {
                is RangedValueComplicationData -> {
                    assertEquals(tag, "${s.level}%", (d.text as PlainComplicationText).getTextAt(c.resources, java.time.Instant.EPOCH).toString())
                    if (look != null) assertEquals(tag, expectedWord(look), title(d))
                    val ramp = d.colorRamp?.colors?.toList()
                    when (look) {
                        State.CHARGING -> assertEquals(tag, listOf(WearColors.charging), ramp)
                        State.CRITICAL -> assertEquals(tag, listOf(WearColors.critical), ramp)
                        else -> assertNull(tag, ramp)
                    }
                }
                is ShortTextComplicationData -> {
                    assertEquals(tag, "${s.level}%", d.text.getTextAt(c.resources, java.time.Instant.EPOCH).toString())
                    if (look != null) assertEquals(tag, expectedWord(look) ?: "Phone", title(d))
                }
                is LongTextComplicationData, is MonochromaticImageComplicationData, is SmallImageComplicationData -> Unit
                else -> error("$tag: $d")
            }
            assertTrue(tag, descOf(d).startsWith("${kind.name.lowercase()} ${s.level}%"))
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
        for (style in GlyphStyle.entries) {
            assertEquals(R.drawable.ic_bs_phoneoff, stateIconRes(away(), now, style))
            val d = build(ComplicationType.SHORT_TEXT, away(), style) as ShortTextComplicationData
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
            // Each icon tinted only while its device charges (green) or is critical (red).
            assertEquals(tag, tintFor(pl), tintOf(d.monochromaticImage!!.image))
            assertEquals(tag, tintFor(wl), tintOf(d.monochromaticImage!!.ambientImage!!))
            // A full-colour image only while either device is charging or critical; it then carries the watch in its ambient slot.
            val coloured = setOf(State.CHARGING, State.CRITICAL)
            if (pl in coloured || wl in coloured) {
                assertEquals(tag, SmallImageType.ICON, d.smallImage!!.type)
                assertNotNull(tag, d.smallImage!!.ambientImage)
            } else {
                assertNull(tag, d.smallImage)
            }
            assertTargetsLauncher(tag, d.tapAction)
        }
        val noWatch = buildCombined(c, device(State.NORMAL), null, GlyphStyle.INSIDE, now) as LongTextComplicationData
        assertEquals(R.drawable.ic_bs_watch, noWatch.monochromaticImage!!.ambientImage!!.resId)
        assertNull(noWatch.smallImage)
        val away = buildCombined(c, away().copy(level = 50), device(State.NORMAL, DeviceKind.WATCH), GlyphStyle.INSIDE, now) as LongTextComplicationData
        assertEquals("﻿50% 1h", away.text.getTextAt(c.resources, java.time.Instant.EPOCH).toString())
        assertEquals(R.drawable.ic_bs_phoneoff, away.monochromaticImage!!.image.resId)
        assertNull(away.smallImage)
    }

    private fun assertTargetsLauncher(tag: String, tap: PendingIntent?) {
        assertNotNull(tag, tap)
        val shadow = shadowOf(tap)
        assertTrue(tag, shadow.isActivity)
        assertTrue(tag, shadow.isImmutable)
        val intent = shadow.savedIntent
        assertEquals(tag, MainActivity::class.java.name, intent.component!!.className)
        assertEquals(tag, Intent.ACTION_MAIN, intent.action)
        assertTrue(tag, intent.hasCategory(Intent.CATEGORY_LAUNCHER))
        assertTrue(tag, intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun tapOpensTheWatchAppsLauncherActivity() {
        // The manifest's launcher activity is the one every tap opens.
        val launcher = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(c.packageName), 0)
        assertEquals(listOf(MainActivity::class.java.name), launcher.map { it.activityInfo.name })
        for ((source, kind) in sources) for (look in State.entries) for (type in types) {
            assertTargetsLauncher("$source $look $type", build(type, device(look, kind), GlyphStyle.INSIDE, source)!!.tapAction)
        }
        assertTargetsLauncher("away", build(ComplicationType.SHORT_TEXT, away(), GlyphStyle.INSIDE)!!.tapAction)
    }

    @Test fun tapRequestCodesNeverCollide() {
        val codes = ComplicationSource.entries.flatMap { src -> ComplicationType.entries.map { src.requestCode(it) } }
        assertEquals(codes.size, codes.toSet().size)
        assertFalse(codes.any { it == 0 || it == 1 }) // find watch's PendingIntents
        val built = sources.flatMap { (src, kind) -> types.map { shadowOf(build(it, device(State.NORMAL, kind), GlyphStyle.INSIDE, src)!!.tapAction).requestCode } } +
            shadowOf(buildCombined(c, device(State.NORMAL), null, GlyphStyle.INSIDE, now).tapAction).requestCode
        assertEquals(built.size, built.toSet().size)
    }

    @Test fun everyServicePreviewHasATapAction() {
        val services: List<Pair<SuspendingComplicationDataSourceService, ComplicationType>> = listOf(
            Robolectric.buildService(PhoneComplicationService::class.java).create().get() to ComplicationType.SHORT_TEXT,
            Robolectric.buildService(WatchComplicationService::class.java).create().get() to ComplicationType.RANGED_VALUE,
            Robolectric.buildService(LowestComplicationService::class.java).create().get() to ComplicationType.SMALL_IMAGE,
            Robolectric.buildService(CombinedComplicationService::class.java).create().get() to ComplicationType.LONG_TEXT,
            Robolectric.buildService(RingComplicationService::class.java).create().get() to ComplicationType.SMALL_IMAGE,
        )
        for ((svc, type) in services) assertTargetsLauncher(svc.javaClass.simpleName, svc.getPreviewData(type)!!.tapAction)
    }

    @Test fun styleIsSavedAndDefaultsToInside() {
        assertEquals(GlyphStyle.INSIDE, ComplicationStyle.get(c))
        c.getSharedPreferences("complication-style", Context.MODE_PRIVATE).edit().putString("glyph", "b").commit()
        assertEquals(GlyphStyle.LEFT, ComplicationStyle.get(c))
    }

    // ---- full-colour bitmaps, drawn for real ----

    private fun isRed(p: Int) = Color.alpha(p) > 200 && Color.red(p) > 200 && Color.green(p) < 140 && Color.blue(p) < 140
    private fun isGreen(p: Int) = Color.alpha(p) > 200 && Color.green(p) > 180 && Color.red(p) < 160
    private fun isWhite(p: Int) = Color.alpha(p) > 200 && Color.red(p) > 230 && Color.green(p) > 230 && Color.blue(p) > 230

    private fun pixels(b: Bitmap): IntArray = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun bitmapsAreGreenChargingRedCriticalElseWhite() {
        for (kind in DeviceKind.entries) for (style in GlyphStyle.entries) for (look in State.entries) {
            val b = lookBitmap(c, look, ComplicationIcons.glyph(kind, look, style))
            val opaque = pixels(b).filter { Color.alpha(it) > 200 }
            val tag = "$kind $look $style"
            assertTrue(tag, opaque.size > 100)
            when (look) {
                State.CHARGING -> assertTrue(tag, opaque.all(::isGreen))
                State.CRITICAL -> assertTrue(tag, opaque.all(::isRed)) // device and "!" badge alike
                else -> assertTrue(tag, opaque.all(::isWhite))
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun criticalSmallImageIsAllRed() {
        val d = build(ComplicationType.SHORT_TEXT, device(State.CRITICAL), GlyphStyle.INSIDE) as ShortTextComplicationData
        val drawable = d.smallImage!!.image.loadDrawable(c)!!
        val b = Bitmap.createBitmap(ColourIcons.SIZE, ColourIcons.SIZE, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, b.width, b.height)
        drawable.draw(android.graphics.Canvas(b))
        val opaque = pixels(b).filter { Color.alpha(it) > 200 }
        assertTrue(opaque.size > 100)
        assertTrue(opaque.all(::isRed))
    }

    // ---- The neutral SmallImage: a face that kept the last SmallImage (Analog M4) kept the green one after the phone was unplugged ----

    private val replacing = listOf(NeutralImage.ICON_RES, NeutralImage.PHOTO_RES, NeutralImage.TRANSPARENT, NeutralImage.WHITE)

    @Test fun theDefaultKeepsTodaysDataUntilTheChoiceIsMade() {
        assertEquals(NeutralImage.NONE, NEUTRAL_IMAGE)
    }

    @Test fun aStrategyThatAttachesASmallImageAttachesOneInEveryState() {
        // Charging, critical and neutral alike: each update then carries its own SmallImage, so none can be left over from an earlier one.
        for (mode in replacing) for (pl in State.entries) for (wl in State.entries) {
            val tag = "$mode $pl $wl"
            val d = buildCombined(c, device(pl), device(wl, DeviceKind.WATCH), GlyphStyle.INSIDE, now, mode) as LongTextComplicationData
            assertNotNull(tag, d.smallImage)
            assertNotNull(tag, d.smallImage!!.ambientImage)
            assertEquals(tag, if (mode == NeutralImage.PHOTO_RES && pl !in setOf(State.CHARGING, State.CRITICAL) && wl !in setOf(State.CHARGING, State.CRITICAL)) SmallImageType.PHOTO else SmallImageType.ICON, d.smallImage!!.type)
        }
    }

    @Test fun neverAttachesNoSmallImageInAnyStateAndTheStateStaysInTheMonochromeImage() {
        for (pl in State.entries) for (wl in State.entries) {
            val tag = "$pl $wl"
            val d = buildCombined(c, device(pl), device(wl, DeviceKind.WATCH), GlyphStyle.INSIDE, now, NeutralImage.NEVER) as LongTextComplicationData
            assertNull(tag, d.smallImage)
            assertEquals(tag, tintFor(pl), tintOf(d.monochromaticImage!!.image))
            assertEquals(tag, ComplicationIcons.glyph(DeviceKind.PHONE, pl, GlyphStyle.INSIDE), d.monochromaticImage!!.image.resId)
        }
    }

    @Test fun noneAttachesOnlyWhileColouredWhichIsWhatCanStick() {
        val charging = buildCombined(c, device(State.CHARGING), device(State.NORMAL, DeviceKind.WATCH), GlyphStyle.INSIDE, now, NeutralImage.NONE) as LongTextComplicationData
        val neutral = buildCombined(c, device(State.NORMAL), device(State.NORMAL, DeviceKind.WATCH), GlyphStyle.INSIDE, now, NeutralImage.NONE) as LongTextComplicationData
        assertNotNull(charging.smallImage); assertNull(neutral.smallImage)
    }

    /** The watch's icon (the monochromatic image's ambient image: the slot Analog M4 reads for it) is the same whatever the neutral strategy. */
    @Test fun theWatchIconDoesNotChangeWithTheStrategy() {
        for (pl in State.entries) for (wl in State.entries) {
            val base = buildCombined(c, device(pl), device(wl, DeviceKind.WATCH), GlyphStyle.INSIDE, now, NeutralImage.NONE) as LongTextComplicationData
            for (mode in NeutralImage.entries) {
                val d = buildCombined(c, device(pl), device(wl, DeviceKind.WATCH), GlyphStyle.INSIDE, now, mode) as LongTextComplicationData
                val tag = "$mode $pl $wl"
                assertEquals(tag, base.monochromaticImage!!.ambientImage!!.resId, d.monochromaticImage!!.ambientImage!!.resId)
                assertEquals(tag, tintOf(base.monochromaticImage!!.ambientImage!!), tintOf(d.monochromaticImage!!.ambientImage!!))
            }
        }
    }

    @Test fun deviceDataFollowsTheSameStrategies() {
        val types = listOf(ComplicationType.SHORT_TEXT, ComplicationType.RANGED_VALUE, ComplicationType.LONG_TEXT)
        for (type in types) for (look in listOf(State.CHARGING, State.NORMAL, State.CRITICAL)) {
            for (mode in replacing) assertNotNull("$type $look $mode", smallOf(buildDeviceData(c, type, device(look), "Phone", ComplicationSource.PHONE, GlyphStyle.INSIDE, now, mode)!!))
            assertNull("$type $look NEVER", smallOf(buildDeviceData(c, type, device(look), "Phone", ComplicationSource.PHONE, GlyphStyle.INSIDE, now, NeutralImage.NEVER)!!))
        }
        // A SMALL_IMAGE complication must carry an image: it gets the neutral white one, whatever the strategy.
        for (mode in NeutralImage.entries) for (look in State.entries) {
            val d = buildDeviceData(c, ComplicationType.SMALL_IMAGE, device(look), "Phone", ComplicationSource.PHONE, GlyphStyle.INSIDE, now, mode)
            assertNotNull("$mode $look", smallOf(d!!))
        }
    }

    // ---- SmallImageGate: a face keeps the last SmallImage, so leaving charging / critical answers "no data" once first ----

    private class MemStore : SmallImageGate.Store {
        val had = HashMap<String, Boolean>()
        val pending = HashMap<String, Boolean>()
        override fun had(key: String) = had[key] ?: false
        override fun setHad(key: String, value: Boolean) { had[key] = value }
        override fun pending(key: String) = pending[key] ?: false
        override fun setPending(key: String, value: Boolean) { pending[key] = value }
    }

    private fun combined(look: State, watch: State = State.NORMAL, mode: NeutralImage = NeutralImage.NONE) =
        buildCombined(c, device(look), device(watch, DeviceKind.WATCH), GlyphStyle.INSIDE, now, mode)

    @Test fun leavingChargingAnswersNoDataOnceThenTheRealData() {
        val store = MemStore()
        var asked = 0
        fun ask(d: ComplicationData) = SmallImageGate.answer(store, "k", d) { asked++ }
        assertTrue(ask(combined(State.CHARGING)) is LongTextComplicationData)
        val dropped = ask(combined(State.NORMAL))
        assertTrue(dropped is androidx.wear.watchface.complications.data.NoDataComplicationData)
        assertEquals(1, asked)
        val real = ask(combined(State.NORMAL))
        assertTrue(real is LongTextComplicationData)
        assertNull(smallOf(real))
        assertEquals(1, asked)
        // Settled neutral: no more resets.
        assertTrue(ask(combined(State.NORMAL)) is LongTextComplicationData)
        assertEquals(1, asked)
    }

    @Test fun leavingCriticalAndTheWatchChargingAreGatedToo() {
        for ((from, to) in listOf(State.CRITICAL to State.NORMAL, State.CHARGING to State.LOW, State.CRITICAL to State.FULL)) {
            val store = MemStore()
            SmallImageGate.answer(store, "k", combined(from)) {}
            assertTrue("$from -> $to", SmallImageGate.answer(store, "k", combined(to)) {} is androidx.wear.watchface.complications.data.NoDataComplicationData)
        }
        val store = MemStore()
        SmallImageGate.answer(store, "k", combined(State.NORMAL, State.CHARGING)) {}
        assertTrue(SmallImageGate.answer(store, "k", combined(State.NORMAL, State.NORMAL)) {} is androidx.wear.watchface.complications.data.NoDataComplicationData)
    }

    @Test fun otherChangesPassStraightThrough() {
        val store = MemStore()
        var asked = 0
        fun ask(d: ComplicationData) = SmallImageGate.answer(store, "k", d) { asked++ }
        // neutral -> charging -> critical (still a SmallImage) -> charging: nothing to drop each time.
        for (look in listOf(State.NORMAL, State.CHARGING, State.CRITICAL, State.CHARGING, State.CRITICAL)) assertTrue(ask(combined(look)) is LongTextComplicationData)
        assertEquals(0, asked)
    }

    @Test fun eachComplicationInstanceHasItsOwnState() {
        val store = MemStore()
        SmallImageGate.answer(store, "a", combined(State.CHARGING)) {}
        assertTrue(SmallImageGate.answer(store, "b", combined(State.NORMAL)) {} is LongTextComplicationData)
        assertTrue(SmallImageGate.answer(store, "a", combined(State.NORMAL)) {} is androidx.wear.watchface.complications.data.NoDataComplicationData)
    }

    @Test fun deviceDataTypesAreGatedTheSame() {
        for (type in listOf(ComplicationType.RANGED_VALUE, ComplicationType.SHORT_TEXT, ComplicationType.LONG_TEXT)) {
            val store = MemStore()
            fun data(look: State) = buildDeviceData(c, type, device(look), "Phone", ComplicationSource.PHONE, GlyphStyle.INSIDE, now, NeutralImage.NONE)!!
            SmallImageGate.answer(store, "k", data(State.CHARGING)) {}
            assertTrue("$type", SmallImageGate.answer(store, "k", data(State.NORMAL)) {} is androidx.wear.watchface.complications.data.NoDataComplicationData)
            assertTrue("$type", SmallImageGate.answer(store, "k", data(State.NORMAL)) {} !is androidx.wear.watchface.complications.data.NoDataComplicationData)
        }
    }

    @Test fun criticalIsAFilledGlyphLikeCharging() {
        for (kind in DeviceKind.entries) {
            assertTrue("$kind", ComplicationIcons.glyph(kind, State.CRITICAL, GlyphStyle.INSIDE) != ComplicationIcons.glyph(kind, State.LOW, GlyphStyle.INSIDE))
        }
    }
}
