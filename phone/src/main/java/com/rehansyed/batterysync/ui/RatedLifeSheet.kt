package com.rehansyed.batterysync.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.ui.theme.BatteryType

/** Plain decimal text for a field: "30", "7.5", "". */
private fun Double?.field(): String = when {
    this == null -> ""
    this == kotlin.math.floor(this) -> toLong().toString()
    else -> toString()
}

private fun String.number(): Double? = trim().replace(',', '.').toDoubleOrNull()

/**
 * Rated battery life entry for an accessory (DESIGN.md "Health for every device"): hours per
 * full charge, plus an optional capacity in mAh that is only shown.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RatedLifeSheet(
    deviceName: String,
    ratedHours: Double?,
    designMah: Double?,
    onSave: (hours: Double, mah: Double?) -> Unit,
    onDismiss: () -> Unit,
    /** The built-in spec figure for this model, shown as the default; null when the model is not in the table. */
    specHours: Double? = null,
    /** Appended to the spec figure's line ("with noise cancelling on" for earbuds). */
    specSuffix: String = "",
) {
    var hours by remember { mutableStateOf(ratedHours.field()) }
    var mah by remember { mutableStateOf(designMah.field()) }
    val hoursValue = hours.number()
    val hoursOk = hoursValue != null && hoursValue in 0.5..30_000.0
    val mahValue = mah.number()
    val mahOk = mah.isBlank() || (mahValue != null && mahValue in 10.0..20_000.0)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Battery health for $deviceName", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "Headphones and earbuds report only a level, not charge in mAh. So battery-sync times full charges and compares them with the battery life the maker promises.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = hours, onValueChange = { hours = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Rated battery life per charge") }, suffix = { Text("hours") },
                supportingText = {
                    Text(if (specHours != null) "From the maker's spec: ${com.rehansyed.batterysync.shared.RatedLifeTable.hoursText(specHours)} h$specSuffix. Change it to use your own figure."
                    else "From the box or the maker's site. Use the figure for how you listen, for example with noise cancelling on.")
                },
                isError = hours.isNotBlank() && !hoursOk, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            OutlinedTextField(
                value = mah, onValueChange = { mah = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Battery capacity (optional)") }, suffix = { Text("mAh") },
                placeholder = { Text("e.g. 1,200") }, isError = !mahOk, singleLine = true,
                supportingText = { Text("Shown on the device screen only. It does not change the health number.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Icon(painterResource(R.drawable.ic_bs_info), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text("First health number after 3 full charges", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text("A full charge is 90% or more down to 20% or less, with no charging in between.",
                        style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onSave(hoursValue!!, mahValue?.takeIf { mah.isNotBlank() }) }, enabled = hoursOk && mahOk) { Text("Save") }
            }
        }
    }
}

/** Design capacity entry for the watch, used when the watch does not report it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DesignCapacitySheet(deviceName: String, designMah: Double?, onSave: (Double?) -> Unit, onDismiss: () -> Unit, sourceText: String? = null) {
    var mah by remember { mutableStateOf(designMah.field()) }
    val value = mah.number()
    val ok = value != null && value in 10.0..20_000.0
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Design capacity of $deviceName", style = BatteryType.titleLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "The watch measures its battery's capacity from full charges but doesn't know what it was when new. Enter the maker's figure and battery-sync shows health as a percentage of it.",
                style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = mah, onValueChange = { mah = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Design capacity") }, suffix = { Text("mAh") }, placeholder = { Text("e.g. 306") },
                isError = mah.isNotBlank() && !ok, singleLine = true,
                supportingText = { Text(sourceText?.let { "$it. Change it to use your own figure." } ?: "From the maker's spec sheet.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                if (designMah != null) OutlinedButton(onClick = { onSave(null) }) { Text("Clear") }
                OutlinedButton(onClick = onDismiss) { Text("Cancel") }
                Button(onClick = { onSave(value) }, enabled = ok) { Text("Save") }
            }
        }
    }
}
