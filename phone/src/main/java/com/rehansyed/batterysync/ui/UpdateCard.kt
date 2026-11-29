package com.rehansyed.batterysync.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.UpdateActionsModel
import com.rehansyed.batterysync.shared.UpdateBannerModel
import com.rehansyed.batterysync.shared.UpdateRules
import com.rehansyed.batterysync.shared.UpdateStatusText
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.update.AppUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What [UpdateActions] shows: the known release and which buttons and lines go with it. */
internal class UpdateView(val release: UpdateRules.Release, val model: UpdateActionsModel.Model)

/**
 * The update state the Devices banner and the Settings row render, or null when there is nothing to
 * show (Play build, no release known, or everything current). Re-reads the connected watch's version
 * whenever its report changes; the check itself runs when the app opens or resumes ([AppUpdates.init]).
 * A manual "Check now" works with the automatic check off, so whatever release is known counts.
 */
@Composable
internal fun rememberUpdateView(vm: AppViewModel): UpdateView? {
    if (!AppUpdates.SUPPORTED) return null
    val context = LocalContext.current
    val devices by vm.devices.collectAsState()
    val release by AppUpdates.release.collectAsState()
    val watch by AppUpdates.watch.collectAsState()
    val mismatch by AppUpdates.signingMismatch.collectAsState()
    val watchDevice = devices.firstOrNull { it.deviceId == "watch" }
    LaunchedEffect(watchDevice?.timestampMs) {
        AppUpdates.load(context)
        AppUpdates.refreshWatch(context)
    }
    val r = release ?: return null
    val model = buildUpdateModel(r, watch, watchDevice, mismatch)
    return if (model.visible) UpdateView(r, model) else null
}

/** The buttons and lines for [r] given the connected [watch] (null when none), the watch's last report and the signing check. */
internal fun buildUpdateModel(r: UpdateRules.Release, watch: AppUpdates.WatchInfo?, watchDevice: BatteryState?, mismatch: Boolean) =
    UpdateActionsModel.of(
        releaseAvailable = true,
        phoneBehind = UpdateRules.offerPhone(r, AppUpdates.installedCode),
        releaseWatchCode = r.watchCode.takeIf { r.watchUrl != null },
        // Connected: what the watch reports now. Away: the last version it reported.
        watchCode = if (watch != null) watch.code else watchDevice?.appVersionCode,
        watchReachable = watch != null,
        watchPaired = watchDevice != null || watch != null,
        signingMatches = !mismatch,
    )

/**
 * Update work that outlives the sheet and the tab: the banner, the sheet and the Settings row all show it.
 * Runs on an app-wide scope so closing the sheet does not cancel a download.
 */
internal object UpdateWork {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phone = MutableStateFlow(false)
    private val watch = MutableStateFlow(false)

    /** The phone update is downloading or being handed to the installer. */
    val phoneBusy: StateFlow<Boolean> = phone

    /** The watch update is downloading or being sent. */
    val watchBusy: StateFlow<Boolean> = watch

    fun updatePhone(context: android.content.Context, release: UpdateRules.Release) {
        if (phone.value) return
        phone.value = true
        scope.launch { try { AppUpdates.installPhone(context.applicationContext, release) } finally { phone.value = false } }
    }

    fun sendToWatch(context: android.content.Context, release: UpdateRules.Release) {
        if (watch.value) return
        watch.value = true
        scope.launch { try { AppUpdates.sendToWatch(context.applicationContext, release) } finally { watch.value = false } }
    }
}

/**
 * Sideload builds, Devices tab: one banner line, "battery-sync X is out" with one action ([UpdateBannerModel]).
 * Tapping the banner opens a sheet with everything else ([UpdateActions]). Shows nothing in the Play build,
 * when updates are switched off, or when everything is current.
 */
@Composable
fun UpdateCard(vm: AppViewModel, onDataSettings: () -> Unit = {}) {
    val view = rememberUpdateView(vm)
    val context = LocalContext.current
    val phoneStatus by AppUpdates.phoneStatus.collectAsState()
    val sendStatus by AppUpdates.sendStatus.collectAsState()
    val progress by AppUpdates.downloadProgress.collectAsState()
    val flow by AppUpdates.watchFlow.collectAsState()
    val knownRelease by AppUpdates.release.collectAsState()
    val phoneBusy by UpdateWork.phoneBusy.collectAsState()
    val watchBusy by UpdateWork.watchBusy.collectAsState()
    var sheet by rememberSaveable { mutableStateOf(false) }
    // The watch send flow wins while it runs and for a few seconds after: "Watch updated to X" shows even
    // though the watch is no longer behind (the view is then null).
    val flowLine = if (phoneBusy) null else UpdateBannerModel.ofFlow(flow)
    val line = flowLine ?: view?.let {
        UpdateBannerModel.of(
            it.release.versionName, it.model, phoneBusy, watchBusy, progress, phoneStatus, sendStatus,
            phoneDownloading = phoneStatus?.startsWith("Downloading") == true,
        )
    } ?: return
    val release = view?.release ?: knownRelease
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))) {
        BannerRow(
            R.drawable.ic_bs_refresh, line.text, line.action.label,
            onAction = {
                when (line.action) {
                    UpdateBannerModel.Action.UPDATE_PHONE -> release?.let { UpdateWork.updatePhone(context, it) }
                    UpdateBannerModel.Action.SEND_TO_WATCH, UpdateBannerModel.Action.RETRY -> release?.let { UpdateWork.sendToWatch(context, it) }
                    UpdateBannerModel.Action.DETAILS, UpdateBannerModel.Action.NONE -> sheet = true
                }
            },
            maxLines = 1,
            onBannerClick = { sheet = true },
        )
        // Thin bar along the bottom edge, in the banner's own on-colour so it reads on the heat container.
        val bar = LocalBatteryColors.current.onHeatContainer
        val track = bar.copy(alpha = 0.2f)
        val barMod = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
        when (line.bar) {
            UpdateBannerModel.Bar.DETERMINATE -> LinearProgressIndicator(
                progress = { (line.percent ?: 0) / 100f }, modifier = barMod, color = bar, trackColor = track, gapSize = 0.dp, drawStopIndicator = {},
            )
            UpdateBannerModel.Bar.INDETERMINATE -> LinearProgressIndicator(modifier = barMod, color = bar, trackColor = track)
            UpdateBannerModel.Bar.NONE -> Unit
        }
    }
    if (sheet && view != null) UpdateSheet(view, onDataSettings) { sheet = false }
}

/** Everything the banner leaves out: the phone and watch rows, notes, release page, fallbacks and messages. */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun UpdateSheet(view: UpdateView, onDataSettings: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("battery-sync ${view.release.versionName} is out", style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            UpdateActions(view, MaterialTheme.colorScheme.onSurface) { onDismiss(); onDataSettings() }
        }
    }
}

/**
 * The update buttons and lines, shared by the Devices sheet and the Settings row so they never diverge:
 * "Update phone" (or, when the installed copy is signed by someone else, why it can't and where to go),
 * "Send to watch" (or "Watch not connected" when the watch is away), progress, notes and the release page.
 */
@Composable
internal fun UpdateActions(view: UpdateView, onCard: Color, onDataSettings: () -> Unit) {
    val context = LocalContext.current
    val watch by AppUpdates.watch.collectAsState()
    val sendStatus by AppUpdates.sendStatus.collectAsState()
    val phoneStatus by AppUpdates.phoneStatus.collectAsState()
    val sending by UpdateWork.watchBusy.collectAsState()
    val updating by UpdateWork.phoneBusy.collectAsState()
    var notesOpen by remember { mutableStateOf(false) }
    val r = view.release
    val m = view.model

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (m.updatePhone) {
            UpdateRow("Phone app", if (updating) "Updating…" else "Update phone", onCard) {
                UpdateWork.updatePhone(context, r)
            }
            phoneStatus?.let { Text(it, style = BatteryType.bodyMedium, color = onCard) }
            TextButton(onClick = { AppUpdates.openPhoneDownload(context, r) }) { Text("Download in browser") }
        }
        if (m.signingMismatch) {
            Text(UpdateActionsModel.PHONE_SIGNING_MISMATCH, style = BatteryType.bodyMedium, color = onCard)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                FilledTonalButton(onClick = { AppUpdates.openReleasePage(context, r) }) { Text("Release page") }
                TextButton(onClick = onDataSettings) { Text("Data settings") }
            }
        }
        if (m.sendToWatch) {
            UpdateRow(UpdateStatusText.watchLabel(watch?.name, watch?.code), if (sending) "Sending…" else "Send to watch", onCard) {
                UpdateWork.sendToWatch(context, r)
            }
            sendStatus?.let { Text(it, style = BatteryType.bodyMedium, color = onCard) }
            // Wear OS has no screen for "Install unknown apps": until the watch reports it can install, show the one-time grant.
            if (watch?.installAllowed != true) PermissionSteps(context, onCard)
        }
        if (m.watchNotConnected) Text(UpdateActionsModel.WATCH_NOT_CONNECTED, style = BatteryType.bodyMedium, color = onCard)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { notesOpen = !notesOpen }) { Text(if (notesOpen) "Hide what's new" else "What's new") }
            if (!m.signingMismatch) TextButton(onClick = { AppUpdates.openReleasePage(context, r) }) { Text("Release page") }
        }
        if (notesOpen) Text(r.notes.ifBlank { "No notes for this release." }, style = BatteryType.bodyMedium, color = onCard)
    }
}

/** The one-time command that lets the watch install updates, with Copy (a command is unreadable on a watch). */
@Composable
private fun PermissionSteps(context: android.content.Context, onCard: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("The watch needs a one-time permission to install updates. With the watch connected over adb, run this on a computer:",
            style = BatteryType.bodyMedium, color = onCard)
        Text(UpdateRules.ALLOW_INSTALLS_COMMAND, style = BatteryType.bodyMedium.copy(fontFamily = FontFamily.Monospace), color = onCard,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(10.dp))
        TextButton(onClick = {
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("adb command", UpdateRules.ALLOW_INSTALLS_COMMAND))
        }) { Text("Copy") }
    }
}

@Composable
private fun UpdateRow(label: String, action: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = BatteryType.bodyLarge, color = color, modifier = Modifier.weight(1f))
        FilledTonalButton(onClick = onClick) { Text(action) }
    }
}
