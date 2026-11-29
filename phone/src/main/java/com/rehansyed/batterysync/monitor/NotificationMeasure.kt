package com.rehansyed.batterysync.monitor

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import com.rehansyed.batterysync.shared.HeadBlock
import com.rehansyed.batterysync.shared.NotifLayout

/**
 * Text widths for the notification's fit decisions (HANDOVER §6). RemoteViews cannot be measured,
 * so this measures the same strings with a [Paint] of the real sizes (14sp head, 12sp marks, 17sp
 * and 11sp block, all scaled by the user's font size) against an estimate of the content width: the
 * screen minus the shade and card padding (measured on a Pixel 8: 291dp of 411dp).
 */
class NotificationMeasure(context: Context) {
    private val dm = context.resources.displayMetrics

    private fun px(dp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, dm)

    private fun paint(sp: Float, medium: Boolean = false) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
        typeface = Typeface.create(if (medium) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }

    private val head = paint(14f)
    private val marks = paint(12f)
    private val num = paint(17f, medium = true)
    private val label = paint(11f)

    /** Width of the notification's content area, px. */
    val contentPx: Float = (dm.widthPixels - px(CHROME_DP)).coerceAtLeast(px(MIN_CONTENT_DP))

    /** Gap between the two marks, px. */
    val marksGapPx: Float = px(8f)

    val headMeasure: (String) -> Float = { head.measureText(it) }
    val marksMeasure: (String) -> Float = { marks.measureText(it) }

    /**
     * Width of the head block in dp: its text plus 10dp padding each side, at least 76dp and at most
     * [NotifLayout.blockMaxDp]. The flag is true when the text needs more than the cap.
     */
    fun blockDp(block: HeadBlock?, layout: NotifLayout): Pair<Float, Boolean> {
        if (block == null) return 0f to false
        val textPx = maxOf(num.measureText(block.num), label.measureText(block.label))
        val want = textPx / dm.density + 20f
        val cap = layout.blockMaxDp.toFloat()
        return want.coerceIn(MIN_BLOCK_DP, cap) to (want > cap)
    }

    /** Width left for the head text next to the block, px. */
    fun headWidthPx(block: HeadBlock?, layout: NotifLayout): Float {
        val blockPx = if (block == null) 0f else px(blockDp(block, layout).first + BLOCK_MARGIN_DP)
        return (contentPx - blockPx - px(SAFETY_DP)).coerceAtLeast(px(MIN_CONTENT_DP / 2))
    }

    /** Width of the marks row, px. */
    val marksWidthPx: Float get() = contentPx - px(SAFETY_DP)

    companion object {
        /** Screen width minus the shade and card padding, dp (411dp wide screen: 291dp of content, plus a little margin). */
        private const val CHROME_DP = 120f
        private const val MIN_CONTENT_DP = 200f
        private const val MIN_BLOCK_DP = 76f
        private const val BLOCK_MARGIN_DP = 12f
        private const val SAFETY_DP = 4f
    }
}
