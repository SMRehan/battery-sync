package com.rehansyed.batterysync.wear.complication

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.widget.GridLayout
import android.widget.ImageView
import com.rehansyed.batterysync.wear.R

/** Debug only: the ring bitmap in its states (normal, low phone, phone away, ambient) at 1.5x. */
class RingPreviewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val phone = 0xFFB4D273.toInt(); val acc = 0xFF82D2E8.toInt(); val low = 0xFFFFB4AB.toInt(); val stale = 0xFF909284.toInt()
        val normal = RingModel(
            listOf(RingArc(82, phone, R.drawable.ic_bs_phone), RingArc(100, acc, ComplicationIcons.iconFor(com.rehansyed.batterysync.shared.DeviceKind.WATCH, com.rehansyed.batterysync.shared.ChargeDisplay.Kind.NOT_CHARGING, false)),
                RingArc(12, low, ComplicationIcons.iconFor(com.rehansyed.batterysync.shared.DeviceKind.CONTROLLER, com.rehansyed.batterysync.shared.ChargeDisplay.Kind.NOT_CHARGING, true)), RingArc(58, acc, R.drawable.ic_bs_buds)),
            "12", low, "",
        )
        val away = RingModel(
            listOf(RingArc(82, stale, R.drawable.ic_bs_phoneoff), RingArc(100, acc, ComplicationIcons.iconFor(com.rehansyed.batterysync.shared.DeviceKind.WATCH, com.rehansyed.batterysync.shared.ChargeDisplay.Kind.NOT_CHARGING, false)),
                RingArc(12, stale, R.drawable.ic_bs_unlinked), RingArc(58, stale, R.drawable.ic_bs_unlinked)),
            "1h", stale, "",
        )
        val two = RingModel(
            listOf(RingArc(64, phone, ComplicationIcons.iconFor(com.rehansyed.batterysync.shared.DeviceKind.PHONE, com.rehansyed.batterysync.shared.ChargeDisplay.Kind.CHARGING, false)), RingArc(100, acc, ComplicationIcons.iconFor(com.rehansyed.batterysync.shared.DeviceKind.WATCH, com.rehansyed.batterysync.shared.ChargeDisplay.Kind.NOT_CHARGING, false))),
            "64", phone, "",
        )
        val grid = GridLayout(this).apply { columnCount = 2; setBackgroundColor(Color.BLACK) }
        listOf(normal to false, away to false, two to false, normal to true).forEach { (m, amb) ->
            grid.addView(ImageView(this).apply {
                setImageBitmap(RingRenderer.render(this@RingPreviewActivity, m, amb))
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = GridLayout.LayoutParams().apply { width = 150; height = 150; setMargins(8, 8, 8, 8) }
            })
        }
        setContentView(grid)
    }
}
