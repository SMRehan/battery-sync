package com.rehansyed.batterysync.ui

import android.app.Application
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewModelScope
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.mac.BleMacTransport
import com.rehansyed.batterysync.mac.MacLinkFailure
import com.rehansyed.batterysync.mac.MacPairState
import com.rehansyed.batterysync.mac.MacSync
import com.rehansyed.batterysync.ui.theme.BatteryType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Holds one pairing attempt for the Add Mac screen; leaving the screen cancels it. */
class MacPairViewModel(app: Application) : AndroidViewModel(app) {
    private val sync = MacSync.get(app)
    private var handle: MacSync.PairHandle? = null
    private val _state = MutableStateFlow<MacPairState>(MacPairState.Idle)
    val state: StateFlow<MacPairState> get() = _state

    fun start() {
        handle?.cancel()
        val h = sync.startPairing()
        handle = h
        viewModelScope.launch { h.state.collect { if (handle === h) _state.value = it } }
    }

    fun fail(reason: MacLinkFailure) { _state.value = MacPairState.Failed(reason) }

    fun decide(match: Boolean) { handle?.decide(match) }

    /** Drops the link and goes back to idle (the screen was left). */
    fun reset() {
        handle?.cancel()
        handle = null
        _state.value = MacPairState.Idle
    }

    override fun onCleared() { handle?.cancel() }
}

/** "482913" as "482 913" for reading aloud and comparing. */
internal fun groupCode(code: String): String = if (code.length == 6) "${code.substring(0, 3)} ${code.substring(3)}" else code

/** Settings › Add Mac: scan, compare the code with the one on the Mac, pair. Three steps, one screen. */
@Composable
fun AddMacScreen(onDone: () -> Unit, vm: MacPairViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    var blocked by remember { mutableStateOf<MacLinkFailure?>(null) }
    var code by remember { mutableStateOf("") }
    var macName by remember { mutableStateOf<String?>(null) }
    (state as? MacPairState.Comparing)?.let { code = it.sas; macName = it.macName }

    fun begin() {
        val reason = when {
            !BleMacTransport.supported() -> MacLinkFailure.UNSUPPORTED
            !BleMacTransport.hasPermissions(context) -> MacLinkFailure.NO_PERMISSION
            !BleMacTransport.bluetoothOn(context) -> MacLinkFailure.BLUETOOTH_OFF
            else -> null
        }
        blocked = reason
        if (reason == null) vm.start() else vm.reset()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { begin() }
    LaunchedEffect(Unit) {
        if (BleMacTransport.supported() && !BleMacTransport.hasPermissions(context)) permissions.launch(BleMacTransport.permissions) else begin()
    }
    DisposableEffect(Unit) { onDispose { vm.reset() } }

    val failure = blocked ?: (state as? MacPairState.Failed)?.failure
    val step = when {
        failure != null || state is MacPairState.Paired -> 3
        state is MacPairState.Comparing || state is MacPairState.WaitingForMac -> 2
        else -> 1
    }

    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(screenInsets).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Step $step of 3", style = BatteryType.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            failure != null -> {
                Heading("Could not add your Mac")
                Text(failure.message, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (failure != MacLinkFailure.UNSUPPORTED) {
                        Button(onClick = {
                            if (failure == MacLinkFailure.NO_PERMISSION && BleMacTransport.supported()) permissions.launch(BleMacTransport.permissions) else begin()
                        }) { Text(if (failure == MacLinkFailure.NO_PERMISSION) "Allow" else "Try again") }
                    }
                    TextButton(onClick = onDone) { Text("Close") }
                }
            }
            state is MacPairState.Paired -> {
                Heading("Paired with ${(state as MacPairState.Paired).macName}")
                Text("Your Mac's battery and the devices connected to it now show in your device list. The phone syncs with it about every 15 minutes, and live while this app is open.",
                    style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Button(onClick = onDone) { Text("Done") }
            }
            state is MacPairState.Comparing || state is MacPairState.WaitingForMac -> {
                Heading("Does this code match the one on your Mac?")
                val waiting = state is MacPairState.WaitingForMac
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 28.dp)
                        .semantics { contentDescription = "Pairing code ${code.toList().joinToString(" ")}" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(groupCode(code), style = BatteryType.numeralLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                if (waiting) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Text("Waiting for your Mac to confirm. Confirm the code in its popover.", style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onDone) { Text("Cancel") }
                } else {
                    Text(
                        "On your Mac, click the battery-sync icon in the menu bar (it says Pair?) and compare the code. Only tap They match if both are the same." +
                            (macName?.let { " Connected to $it." } ?: ""),
                        style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.decide(true) }) { Text("They match") }
                        TextButton(onClick = { vm.decide(false); onDone() }) { Text("Cancel") }
                    }
                }
            }
            else -> {
                Heading("Looking for your Mac")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text("Open battery-sync for Mac on your Mac. This screen moves on when the phone finds it.", style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, style = BatteryType.headlineMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
}
