package com.rehansyed.batterysync.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme

/**
 * The Material colour scheme the app runs in: the system's dynamic scheme on Android 12+, else the brand
 * scheme. [BatterySyncTheme] and the notification's chart both use it, so the two follow the same palette.
 */
fun batteryColorScheme(context: Context, dark: Boolean): ColorScheme {
    val dynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    return when {
        dynamic && dark -> dynamicDarkColorScheme(context)
        dynamic -> dynamicLightColorScheme(context)
        dark -> BrandDarkScheme
        else -> BrandLightScheme
    }
}

/** Whether [context] is in night mode (what `isSystemInDarkTheme()` reads, but usable outside composition). */
fun isNightMode(context: Context): Boolean =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
