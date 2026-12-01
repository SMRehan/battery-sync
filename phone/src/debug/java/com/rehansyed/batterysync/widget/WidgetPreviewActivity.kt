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
import com.rehansyed.batterysync.shared.WidgetSlots
import kotlinx.coroutines.runBlocking
import java.util.Locale

/**
 * Debug-only: draws widgets' RemoteViews at their cell sizes so they can be screenshotted without
 * placing them on a launcher.
 *
 *   adb shell am start -n com.rehansyed.batterysync/.widget.WidgetPreviewActivity \
 *       --es kinds one,small,pair,row,row4,row5,hero,wide --ez night true --ef font 1.0 --es data demo|charging|worst|one|real --ez rtl true \
 *       --es earbuds combined|split --es phone room|always|never --es units ma|w
 *
 * `row4` / `row5` draw the 4x1 at four and five slots; `charging` has the phone and the watch charging with a real current.
 */
class WidgetPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.getStringExtra("pin")?.let { pin ->
            // Asks the launcher to place this size's real widget (the launcher shows a confirmation).
            val cls = when (pin) {
                "one" -> OneWidgetProvider::class.java; "small" -> SmallWidgetProvider::class.java
                "pair" -> PairWidgetProvider::class.java; "row" -> RowWidgetProvider::class.java
                "grid" -> GridWidgetProvider::class.java; "hero" -> HeroWidgetProvider::class.java; "wide" -> WideWidgetProvider::class.java
                else -> TallWidgetProvider::class.java
            }
            val ok = android.appwidget.AppWidgetManager.getInstance(this).requestPinAppWidget(android.content.ComponentName(this, cls), null, null)
            android.util.Log.i("WidgetPreview", "requestPin $pin -> $ok")
            finish(); return
        }
        val night = intent.getBooleanExtra("night", false)
        val font = intent.getFloatExtra("font", 1f)
        val rtl = intent.getBooleanExtra("rtl", false)
        val data = intent.getStringExtra("data") ?: "demo"
        val kinds = (intent.getStringExtra("kinds") ?: "one,small,pair,row,hero,wide,grid,tall").split(',')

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
        val sizes = mapOf(
            "one" to (88 to 88), "small" to (184 to 84), "pair" to (184 to 88), "row" to (384 to 84),
            "grid" to (184 to 184), "hero" to (384 to 184), "tall" to (184 to 280), "wide" to (384 to 184),
            "row4" to (WidgetSlots.rowWidthDp(4) to 84), "row5" to (WidgetSlots.rowWidthDp(5) to 84),
        )
        for (name in kinds) {
            val kind = WidgetKind.valueOf(name.removeSuffix("4").removeSuffix("5").uppercase())
            val (w, h) = sizes.getValue(name)
            column.addView(TextView(ctx).apply { text = "$name  ${w}x$h dp"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f); setTextColor(if (night) Color.WHITE else Color.BLACK) })
            val frame = FrameLayout(ctx)
            val rv = WidgetRenderer.render(ctx, kind, states, settings = settings, widthDp = w, now = now, forceRowPills = WidgetSlots.rowSlotsFor(w), units = units)
            // Android 12+ responsive views: pick the entry for this size, as the launcher would.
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
                s("buds", "Pixel Buds Pro 2", DeviceKind.EARBUDS, 58, left = 64, right = 58, case = 41),
                s("pad", "Controller", DeviceKind.CONTROLLER, 22, ChargeState.CHARGING),
                s("hp", "Headphones", DeviceKind.HEADPHONES, 80, connected = false, ageMin = 180),
            )
        }
    }
}
