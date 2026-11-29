package com.rehansyed.batterysync.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import com.rehansyed.batterysync.shared.DisplayRules

/** Battery colour families for the current theme (DESIGN.md "Battery families"). */
val LocalBatteryColors = staticCompositionLocalOf { BrandLightBattery }

/** M3 type scale mapped from the design tokens. */
private val BatteryTypography = Typography(
    headlineMedium = BatteryType.headlineMedium,
    titleLarge = BatteryType.titleLarge,
    titleMedium = BatteryType.titleMedium,
    bodyLarge = BatteryType.bodyLarge,
    bodyMedium = BatteryType.bodyMedium,
    labelLarge = BatteryType.labelLarge,
    labelMedium = BatteryType.labelMedium,
)

@Composable
fun BatterySyncTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val context = LocalContext.current
    val scheme: ColorScheme = batteryColorScheme(context, dark)
    val battery = if (dynamic) dynamicBatteryColors(dark, scheme) else if (dark) BrandDarkBattery else BrandLightBattery
    CompositionLocalProvider(LocalBatteryColors provides battery) {
        MaterialTheme(colorScheme = scheme, typography = BatteryTypography, shapes = BatteryShapes, content = content)
    }
}

/**
 * Builds battery families from the system tonal palettes (API 31+): phone = accent1,
 * accessory = accent3, stale = neutral2; low keeps the static error tones.
 * Light: fill 70, track 90, content 10. Dark: fill 40, track 20, content 90.
 */
@Composable
private fun dynamicBatteryColors(dark: Boolean, scheme: ColorScheme): BatteryColors {
    val static = if (dark) BrandDarkBattery else BrandLightBattery
    @Composable
    fun family(fill: Int, track: Int, content: Int, chargeFill: Int, chargeStripe: Int) = BatteryRoles(
        fill = colorResource(fill), track = colorResource(track), content = colorResource(content),
        statusBg = colorResource(content), statusGlyph = colorResource(track),
        chargeFill = colorResource(chargeFill), chargeStripe = colorResource(chargeStripe),
    )
    val phone = if (dark) family(android.R.color.system_accent1_600, android.R.color.system_accent1_800, android.R.color.system_accent1_100, android.R.color.system_accent1_700, android.R.color.system_accent1_600)
    else family(android.R.color.system_accent1_300, android.R.color.system_accent1_100, android.R.color.system_accent1_900, android.R.color.system_accent1_400, android.R.color.system_accent1_300)
    val accessory = if (dark) family(android.R.color.system_accent3_600, android.R.color.system_accent3_800, android.R.color.system_accent3_100, android.R.color.system_accent3_700, android.R.color.system_accent3_600)
    else family(android.R.color.system_accent3_300, android.R.color.system_accent3_100, android.R.color.system_accent3_900, android.R.color.system_accent3_400, android.R.color.system_accent3_300)
    val stale = if (dark) family(android.R.color.system_neutral2_600, android.R.color.system_neutral2_800, android.R.color.system_neutral2_100, android.R.color.system_neutral2_700, android.R.color.system_neutral2_600)
    else family(android.R.color.system_neutral2_300, android.R.color.system_neutral2_100, android.R.color.system_neutral2_900, android.R.color.system_neutral2_400, android.R.color.system_neutral2_300)
    // Heat: a light harmonisation of the amber seed toward primary (10 % mix), keeping the static tones' contrast.
    fun harmonise(c: Color) = scheme.primary.copy(alpha = 0.10f).compositeOver(c)
    return static.copy(
        phone = phone, accessory = accessory, stale = stale,
        heat = harmonise(static.heat), heatContainer = harmonise(static.heatContainer),
    )
}

/** Picks the role set for a [DisplayRules.Family]. */
fun BatteryColors.roles(family: DisplayRules.Family): BatteryRoles = when (family) {
    DisplayRules.Family.PHONE -> phone
    DisplayRules.Family.ACCESSORY -> accessory
    DisplayRules.Family.LOW -> low
    DisplayRules.Family.STALE -> stale
}
