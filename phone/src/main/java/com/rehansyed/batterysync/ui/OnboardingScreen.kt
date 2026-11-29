package com.rehansyed.batterysync.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.perapp.UsageAccess
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.ui.theme.BatteryType
import com.rehansyed.batterysync.ui.theme.LocalBatteryColors
import com.rehansyed.batterysync.ui.theme.roles
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private enum class Step { WELCOME, NEARBY, NOTIFICATIONS, USAGE, WATCH }

/** One line of "what / where / what not" under a step's text. */
data class OnboardingFact(@DrawableRes val icon: Int, val title: String, val text: String)

/** Shared step layout: scrolling content above a bottom row with the secondary and primary buttons. */
@Composable
fun OnboardingPage(
    primary: String,
    onPrimary: () -> Unit,
    secondary: String?,
    onSecondary: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) { content() }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (secondary != null) TextButton(onClick = onSecondary, modifier = Modifier.height(48.dp)) { Text(secondary) }
                Button(onClick = onPrimary, modifier = Modifier.height(48.dp)) { Text(primary) }
            }
        }
    }
}

@Composable
private fun StepHeader(@DrawableRes icon: Int?, title: String, body: String) {
    if (icon != null) Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp).size(48.dp))
    Text(title, style = BatteryType.headlineMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = if (icon == null) 16.dp else 0.dp, bottom = 8.dp).semantics { heading() })
    Text(body, style = BatteryType.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 20.dp))
}

@Composable
private fun Facts(facts: List<OnboardingFact>) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)) {
        facts.forEach { f ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(painterResource(f.icon), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text(f.title, style = BatteryType.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(f.text, style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * The Play prominent disclosure for usage access (DESIGN.md Onboarding "usage access disclosure").
 * Shown before Android's usage-access page, never instead of it, with explicit consent buttons.
 */
@Composable
fun UsageDisclosure(onAgree: () -> Unit, onNotNow: () -> Unit, modifier: Modifier = Modifier) {
    OnboardingPage("Agree and continue", onAgree, "Not now", onNotNow, modifier) {
        StepHeader(
            R.drawable.ic_bs_apps, "Show which apps use your battery?",
            "To split battery use by app, battery-sync needs usage access: a record of which apps were open and when.",
        )
        Facts(
            listOf(
                OnboardingFact(R.drawable.ic_bs_check, "What is read", "App names and the times each app was in use. Combined with battery readings to give per-app use."),
                OnboardingFact(R.drawable.ic_bs_lock, "Where it goes", "Nowhere. It's stored on this phone only and deleted with the app. battery-sync has no internet permission."),
                OnboardingFact(R.drawable.ic_bs_close, "What is not read", "Anything inside apps: messages, browsing, photos or location."),
            ),
        )
        Text("Optional. Everything else works without it. Turn it off any time in Android Settings › Usage access.",
            style = BatteryType.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 16.dp))
    }
}

/** First run: welcome, nearby devices, notifications, usage access disclosure, watch. Shown until finished or skipped. */
@Composable
fun OnboardingScreen(vm: AppViewModel, store: OnboardingStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val steps = remember {
        buildList {
            add(Step.WELCOME)
            if (Build.VERSION.SDK_INT >= 31) add(Step.NEARBY)
            if (Build.VERSION.SDK_INT >= 33) add(Step.NOTIFICATIONS)
            if (!UsageAccess.isGranted(context)) add(Step.USAGE)
            add(Step.WATCH)
        }
    }
    var index by rememberSaveable { mutableIntStateOf(0) }
    val step = steps[index.coerceIn(0, steps.lastIndex)]
    fun next() {
        if (index >= steps.lastIndex) scope.launch { store.finish() } else index++
    }
    BackHandler(enabled = index > 0) { index-- }

    val nearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorService.requestPush(context, urgent = false); next()
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        MonitorService.requestPush(context, urgent = false); next()
    }

    when (step) {
        Step.WELCOME -> OnboardingPage("Get started", ::next, null, {}) {
            WelcomeMark()
            StepHeader(null, "Every battery you carry, in one place",
                "Your phone, your watch, earbuds and other Bluetooth devices: level, health, history and when each will run out. Worked out on this phone.")
            Facts(listOf(
                OnboardingFact(R.drawable.ic_bs_offline, "No internet permission", "Nothing you record leaves your phone and watch."),
                OnboardingFact(R.drawable.ic_bs_lock, "No account, no ads", "Open it and it works."),
            ))
        }
        Step.NEARBY -> OnboardingPage("Allow", { nearby.launch(Manifest.permission.BLUETOOTH_CONNECT) }, "Skip", ::next) {
            StepHeader(R.drawable.ic_bs_nearby, "See your earbuds, headphones and controllers",
                "Android calls this permission Nearby devices. battery-sync uses it to read the battery level your Bluetooth devices report.")
            Facts(listOf(
                OnboardingFact(R.drawable.ic_bs_check, "What it reads", "Device name, type and battery level, and whether it's connected."),
                OnboardingFact(R.drawable.ic_bs_close, "What it doesn't", "Your location, or devices that aren't yours."),
            ))
        }
        Step.NOTIFICATIONS -> OnboardingPage("Allow notifications", { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }, "Skip", ::next) {
            StepHeader(R.drawable.ic_bs_bell, "Alerts you choose",
                "Charge alarm at 80%, low battery, heat while charging, and accessories running low. You pick which in Alerts.")
            Facts(listOf(
                OnboardingFact(R.drawable.ic_bs_phone, "One quiet notification stays",
                    "Android requires it while battery-sync records. It lists every connected device and the ones that left in the last 6 hours, and never makes a sound."),
            ))
        }
        Step.USAGE -> UsageDisclosure(
            onAgree = {
                scope.launch { store.setUsageConsent(true) }
                UsageAccess.openSettings(context)
                next()
            },
            onNotNow = { scope.launch { store.setUsageConsent(false) }; next() },
        )
        Step.WATCH -> WatchStep(vm, onDone = ::next)
    }
}

@Composable
private fun WelcomeMark() {
    val c = LocalBatteryColors.current
    Box(Modifier.fillMaxWidth().padding(top = 24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.size(120.dp).clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
            FillBox(82, c.roles(DisplayRules.Family.PHONE), RoundedCornerShape(14.dp), Modifier.fillMaxWidth().height(36.dp)) {}
            FillBox(46, c.roles(DisplayRules.Family.ACCESSORY), RoundedCornerShape(14.dp), Modifier.fillMaxWidth().height(36.dp)) {}
        }
    }
}

@Composable
private fun WatchStep(vm: AppViewModel, onDone: () -> Unit) {
    val devices by vm.devices.collectAsState()
    val watch = devices.firstOrNull { it.kind == DeviceKind.WATCH }
    val ring = MaterialTheme.colorScheme.primary
    val track = androidx.compose.ui.graphics.Color(0xFF3A3A3A)
    val phoneLevel = devices.firstOrNull { it.kind == DeviceKind.PHONE }?.level ?: 82
    OnboardingPage("Done", onDone, null, onDone) {
        Box(Modifier.fillMaxWidth().padding(top = 16.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.size(168.dp).clip(RoundedCornerShape(84.dp)).background(androidx.compose.ui.graphics.Color.Black), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(150.dp)) {
                    val w = 8.dp.toPx()
                    val inset = w / 2
                    val s = Size(size.width - w, size.height - w)
                    drawArc(track, -90f, 360f, false, Offset(inset, inset), s, style = Stroke(w))
                    drawArc(ring, -90f, 360f * phoneLevel / 100f, false, Offset(inset, inset), s, style = Stroke(w, cap = StrokeCap.Round))
                }
                Text("$phoneLevel%", style = BatteryType.numeralMedium, color = androidx.compose.ui.graphics.Color.White)
            }
        }
        Spacer(Modifier.height(16.dp))
        StepHeader(
            null,
            if (watch != null) "${watch.name} found" else "Add your watch",
            "Install battery-sync on the watch to see your phone's battery in a complication and a tile, and to record the watch's own battery.",
        )
        Facts(listOf(OnboardingFact(R.drawable.ic_bs_sync, "Updates within a minute", "Plug in your phone and the watch shows it charging, even while the screen is off.")))
    }
}

/** Shows the first-run flow until it is finished or skipped, then [content]. Waits for the stored flag so nothing flashes. */
@Composable
fun OnboardingGate(vm: AppViewModel, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val store = remember { OnboardingStore(context) }
    val done by remember { store.done.map<Boolean, Boolean?> { it } }.collectAsState(initial = null)
    when (done) {
        null -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        false -> OnboardingScreen(vm, store)
        true -> content()
    }
}
