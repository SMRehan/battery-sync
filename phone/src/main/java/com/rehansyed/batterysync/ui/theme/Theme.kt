package com.rehansyed.batterysync.ui.theme

import android.content.Context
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
import com.rehansyed.batterysync.shared.ConnectionLevel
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
    val context = LocalContext.current
    val scheme: ColorScheme = batteryColorScheme(context, dark)
    val battery = batteryColors(context, dark, scheme)
    CompositionLocalProvider(LocalBatteryColors provides battery) {
        MaterialTheme(colorScheme = scheme, typography = BatteryTypography, shapes = BatteryShapes, content = content)
    }
}

/**
 * Battery colour families by connection level (DESIGN.md "Battery families"): the same fixed blue (self), purple (direct), teal
 * (relayed), red (critical) and grey (not connected) tones on every Android version, light and dark. They do not follow the
 * wallpaper: dynamic palettes made teal grey on blue wallpapers and blue orange on warm ones. Only the heat tones are harmonised
 * toward the dynamic primary (Android 12+).
 */
fun batteryColors(context: Context, dark: Boolean, scheme: ColorScheme = batteryColorScheme(context, dark)): BatteryColors {
    val static = if (dark) BrandDarkBattery else BrandLightBattery
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return static
    // Heat: a light harmonisation of the amber seed toward primary (10 % mix), keeping the static tones' contrast.
    fun harmonise(color: Color) = scheme.primary.copy(alpha = 0.10f).compositeOver(color)
    return static.copy(heat = harmonise(static.heat), heatContainer = harmonise(static.heatContainer))
}

/** Picks the role set for a connection level. */
fun BatteryColors.roles(level: ConnectionLevel): BatteryRoles = roles(DisplayRules.Family.of(level))

/** Picks the role set for a [DisplayRules.Family]. */
fun BatteryColors.roles(family: DisplayRules.Family): BatteryRoles = when (family) {
    DisplayRules.Family.SELF -> self
    DisplayRules.Family.DIRECT -> direct
    DisplayRules.Family.RELAYED -> relayed
    DisplayRules.Family.LOW -> low
    DisplayRules.Family.STALE -> stale
}
