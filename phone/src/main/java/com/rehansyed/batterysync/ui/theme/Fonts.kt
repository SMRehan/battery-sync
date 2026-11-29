package com.rehansyed.batterysync.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.rehansyed.batterysync.R

/**
 * Archivo (variable, OFL, Google Fonts) bundled as `res/font/archivo_variable.ttf`. Weight and
 * width are set per text style through the variable font's `wght` and `wdth` axes (DESIGN.md "Type").
 */
@OptIn(ExperimentalTextApi::class)
internal fun archivoFamily(weight: Int, width: Float): FontFamily = FontFamily(
    Font(
        resId = R.font.archivo_variable,
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(
            FontVariation.weight(weight),
            FontVariation.width(width),
        ),
    ),
)
