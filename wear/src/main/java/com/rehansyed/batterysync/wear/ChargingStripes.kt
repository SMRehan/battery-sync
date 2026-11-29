package com.rehansyed.batterysync.wear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalDensity
import com.rehansyed.batterysync.shared.ChargingFill

/**
 * Charging fill stripes for the watch rows (design/HANDOVER.md §3): a 12 dp tile of 45° bands,
 * 6 dp [fill] and 6 dp [stripe], repeated as a shader and drawn still. Geometry follows [ChargingFill.isStripe].
 */
@Composable
internal fun rememberStripeBrush(fill: Color, stripe: Color): ShaderBrush {
    val density = LocalDensity.current.density
    return remember(density, fill, stripe) {
        val px = ChargingFill.tilePx(density)
        val t = px.toFloat()
        val bitmap = ImageBitmap(px, px)
        val canvas = Canvas(bitmap)
        canvas.drawRect(0f, 0f, t, t, Paint().apply { color = fill })
        val paint = Paint().apply { color = stripe; isAntiAlias = true }
        canvas.drawPath(Path().apply { moveTo(t / 2, 0f); lineTo(t, 0f); lineTo(t, t / 2); close() }, paint)
        canvas.drawPath(Path().apply { moveTo(0f, 0f); lineTo(t, t); lineTo(t / 2, t); lineTo(0f, t / 2); close() }, paint)
        ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
    }
}
