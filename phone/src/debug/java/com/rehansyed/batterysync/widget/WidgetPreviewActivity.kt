package com.rehansyed.batterysync.widget

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.CurrentUnit
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.shared.PhonePolicy
import com.rehansyed.batterysync.shared.WidgetSettings
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * Debug-only: draws widgets' RemoteViews at their cell sizes so they can be screenshotted without
 * placing them on a launcher.
 *
 *   adb shell am start -n com.rehansyed.batterysync/.widget.WidgetPreviewActivity \
 *       --es cells 1x1,2x1,3x1,4x1,5x1,2x2,2x3,4x2,4x3 --ez night true --ef font 1.0 --es data demo|charging|worst|one|real --ez rtl true \
 *       --es earbuds combined|split --es phone room|always|never --es units ma|w --ez hide true
 *
 * The one widget at launcher sizes (columns x rows; about 86n-8 by 100m-16 dp), drawn by the same `renderFor` the launcher update uses.
 * `charging` has the phone and the watch charging with a real current; `hide` is the "hide disconnected devices" setting.
 */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("pin")?.let { pin ->
            // Asks the launcher to place this size's real widget (the launcher shows a confirmation).
            val cls = BatteryWidgetProvider::class.java
            val ok = android.appwidget.AppWidgetManager.getInstance(this).requestPinAppWidget(android.content.ComponentName(this, cls), null, null)
            android.util.Log.i("WidgetPreview", "requestPin $pin -> $ok")
            finish(); return
        }
        val night = intent.getBooleanExtra("night", false)
        val font = intent.getFloatExtra("font", 1f)
        val rtl = intent.getBooleanExtra("rtl", false)
        val data = intent.getStringExtra("data") ?: "demo"
        val cells = (intent.getStringExtra("cells") ?: "1x1,2x1,4x1,2x2,4x2,2x3,4x3").split(',')

        val cfg = Configuration(resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            fontScale = font
            if (rtl) { setLocale(Locale("ur")); setLayoutDirection(Locale("ur")) }
        }
        val ctx = createConfigurationContext(cfg)
        val now = System.currentTimeMillis()
        val states = if (data == "real") runBlocking { WidgetUpdater.loadStates(ctx, now) } else sample(data, now)
        val settings = WidgetSettings(EarbudsMode.parse(intent.getStringExtra("earbuds")), PhonePolicy.parse(intent.getStringExtra("phone")))
        val units = DisplayUnits(current = if (intent.getStringExtra("units") == "w") CurrentUnit.WATT else CurrentUnit.MA)

        val back = if (Build.VERSION.SDK_INT >= 31) ctx.getColor(if (night) android.R.color.system_accent1_800 else android.R.color.system_accent1_200)
        else if (night) Color.parseColor("#263500") else Color.parseColor("#C3C9AE")
        val density = ctx.resources.displayMetrics.density
        fun px(dp: Int) = (dp * density).toInt()

        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(back)
            setPadding(px(14), px(40), px(14), px(14))
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val hide = intent.getBooleanExtra("hide", false)
        for (name in cells) {
            if (name == "picker") {
                // The picker's preview layout (previewLayout, and the source of widget_preview.png) at 384 x 184 dp; the PNG is this at 2x (768 x 368).
                val w = 384
                val h = 184
                column.addView(TextView(ctx).apply { text = "picker ${w}x$h dp" ; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f) })
                column.addView(layoutInflater.cloneInContext(ctx).inflate(com.rehansyed.batterysync.R.layout.widget_preview, null), LinearLayout.LayoutParams(px(w), px(h)))
                continue
            }
            // "r3", "r4", "r5": the 4x1 row at that many slots.
            val rowN = if (name.startsWith("r")) name.drop(1).toInt() else null
            val (c, r) = if (rowN != null) listOf(1, 1) else name.split('x').map { it.toInt() }
            // A launcher never reports a widget wider than the screen: cap the frame at it.
            val w = (if (rowN != null) com.rehansyed.batterysync.shared.WidgetSlots.rowWidthDp(rowN) else com.rehansyed.batterysync.shared.WidgetBuckets.widthOf(c)).coerceAtMost(resources.configuration.screenWidthDp - 28)
            val h = com.rehansyed.batterysync.shared.WidgetBuckets.heightOf(r)
            val bucket = com.rehansyed.batterysync.shared.WidgetBuckets.of(w, h)
            column.addView(TextView(ctx).apply { text = "$name  ${w}x$h dp  ${bucket.size}"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f); setTextColor(if (night) Color.WHITE else Color.BLACK) })
            val frame = FrameLayout(ctx)
            val rv = WidgetRenderer.renderFor(ctx, listOf(android.util.SizeF(w.toFloat(), h.toFloat())), states, settings = settings, now = now, units = units, hideDisconnected = hide)
            frame.addView(rv.apply(ctx, frame))
            column.addView(frame, LinearLayout.LayoutParams(px(w), px(h)).apply { bottomMargin = px(8) })
        }
        setContentView(column, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun sample(kind: String, now: Long): List<BatteryState> {
        fun s(id: String, name: String, k: DeviceKind, level: Int, charge: ChargeState = ChargeState.DISCHARGING, connected: Boolean = true,
              ageMin: Long = 0, left: Int? = null, right: Int? = null, case: Int? = null, pred: String? = null, ma: Int? = null) =
            BatteryState(deviceId = id, name = name, kind = k, level = level, chargeState = charge, connected = connected,
                timestampMs = now - ageMin * 60_000, leftLevel = left, rightLevel = right, caseLevel = case, nextPrediction = pred,
                currentMa = ma, voltageMv = ma?.let { 4_000 })
        return when (kind) {
            "one" -> listOf(s("phone", "Pixel 8", DeviceKind.PHONE, 58, pred = "15% at 23:40"))
            "charging" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 62, ChargeState.CHARGING, ma = 1234),
                s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71, ChargeState.CHARGING, ma = 410),
                s("buds", "Pixel Buds Pro 2", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41),
                s("pad", "Controller", DeviceKind.CONTROLLER, 22, ChargeState.CHARGING),
                s("hp", "Headphones", DeviceKind.HEADPHONES, 80),
            )
            "six" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58, pred = "15% at 23:40"),
                s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41),
                s("pad", "Controller", DeviceKind.CONTROLLER, 22, ChargeState.CHARGING),
                s("kb", "Desk keyboard", DeviceKind.KEYBOARD, 91),
                s("mouse", "Travel mouse", DeviceKind.MOUSE, 58),
            )
            // Combined earbuds is always one ic_bs_buds tile: one bud reporting, one charging, equal buds, a low case.
            "buds-one" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 64, left = 64, case = 41),
            )
            "buds-chg" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41).copy(rightCharging = true),
            )
            "buds-eq" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 60, left = 60, right = 60, case = 55),
            )
            "buds-lowcase" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 72, left = 74, right = 72, case = 9),
            )
            "buds-casebelow" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 72, left = 74, right = 72, case = 30),
            )
            "buds-lowboth" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58), s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 14, left = 14, right = 40, case = 9),
            )
            "kinds" -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58, pred = "15% at 23:40"),
                s("kb", "Desk keyboard", DeviceKind.KEYBOARD, 91),
                s("mouse", "Travel mouse", DeviceKind.MOUSE, 58),
                s("buds", "Pixel Buds Pro 2", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41),
                s("pad", "Controller", DeviceKind.CONTROLLER, 22),
            )
            "worst" -> listOf(
                s("phone", "Pixel 8 Pro of the extremely long name", DeviceKind.PHONE, 3, ChargeState.DISCHARGING, pred = "1% at 23:40"),
                s("watch", "Pixel Watch 2", DeviceKind.WATCH, 12, connected = false, ageMin = 4320),
                s("buds", "Pixel Buds Pro 2 with a really long user-set name", DeviceKind.EARBUDS, 100, left = 100, right = 12, case = 9),
                s("h", "WH-1000XM5", DeviceKind.HEADPHONES, 100, ChargeState.CHARGING),
            )
            else -> listOf(
                s("phone", "Pixel 8", DeviceKind.PHONE, 58, pred = "15% at 23:40"),
                s("watch", "Pixel Watch 2", DeviceKind.WATCH, 71),
                s("buds", "Alex's Buds", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41),
                s("pad", "Controller", DeviceKind.CONTROLLER, 22, ChargeState.CHARGING),
                s("hp", "Headphones", DeviceKind.HEADPHONES, 80, connected = false, ageMin = 180),
            )
        }
    }
}
