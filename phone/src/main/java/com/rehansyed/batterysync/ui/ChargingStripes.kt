package com.rehansyed.batterysync.ui

import android.provider.Settings
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.runtime.State
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import com.rehansyed.batterysync.shared.ChargingFill

/**
 * Charging fill stripes (design/HANDOVER.md §3, "Charging fill"): a 12 dp tile of 45° bands,
 * 6 dp [fill] and 6 dp [stripe], repeated as a shader. Geometry follows [ChargingFill.isStripe].
 */
internal fun stripeTile(tilePx: Int, fill: Color, stripe: Color): ImageBitmap {
    val bitmap = ImageBitmap(tilePx, tilePx)
    val canvas = Canvas(bitmap)
    val t = tilePx.toFloat()
    canvas.drawRect(0f, 0f, t, t, Paint().apply { color = fill })
    val paint = Paint().apply { color = stripe; isAntiAlias = true }
    // The bands where (x - y) mod tile is in [tile/2, tile): a triangle in the top right corner...
    canvas.drawPath(Path().apply { moveTo(t / 2, 0f); lineTo(t, 0f); lineTo(t, t / 2); close() }, paint)
    // ... and the band across the diagonal, which together repeat seamlessly.
    canvas.drawPath(Path().apply { moveTo(0f, 0f); lineTo(t, t); lineTo(t / 2, t); lineTo(0f, t / 2); close() }, paint)
    return bitmap
}

/** The repeating stripe brush, remembered per density and colours; null when [enabled] is false. */
@Composable
internal fun rememberStripeBrush(enabled: Boolean, fill: Color, stripe: Color): ShaderBrush? {
    if (!enabled) return null
    val density = LocalDensity.current.density
    return remember(density, fill, stripe) {
        ShaderBrush(ImageShader(stripeTile(ChargingFill.tilePx(density), fill, stripe), TileMode.Repeated, TileMode.Repeated))
    }
}

/** Animations are off in system settings (the developer / accessibility "remove animations" scale is 0). */
@Composable
internal fun rememberReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    return remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * Stripe drift in px within one tile: 1 dp/s while composed (and so only while visible), still
 * with reduced motion or when there are no stripes. Read it inside a draw lambda so it never recomposes.
 */
@Composable
internal fun rememberStripeDrift(enabled: Boolean): State<Float> {
    val density = LocalDensity.current.density
    val tilePx = ChargingFill.tilePx(density).toFloat()
    if (!enabled || rememberReducedMotion()) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "stripe drift").animateFloat(
        initialValue = 0f, targetValue = tilePx,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = (ChargingFill.TILE_DP * 1000 / ChargingFill.DRIFT_DP_PER_SEC), easing = LinearEasing),
            RepeatMode.Restart,
        ),
        label = "drift",
    )
}
