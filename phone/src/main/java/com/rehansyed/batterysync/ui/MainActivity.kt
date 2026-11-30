package com.rehansyed.batterysync.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.monitor.MonitorService
import com.rehansyed.batterysync.ui.theme.BatterySyncTheme
import com.rehansyed.batterysync.widget.WidgetIntents

private sealed interface Screen {
    data object Devices : Screen
    data object History : Screen
    data object Alerts : Screen
    data object Settings : Screen
    data object AllAlerts : Screen
    data object Phone : Screen
    data object Health : Screen
    data object DataSource : Screen
    data object HomeAssistant : Screen
    data object DataSettings : Screen
    data object StatusCheck : Screen
    data object Apps : Screen
    data object Sessions : Screen
    data class SessionsFor(val subject: String) : Screen
    data object Wear : Screen
    data object AddMac : Screen
    data class Session(val id: String) : Screen
    data class Device(val id: String, val name: String) : Screen
}

/** Device (id, name) a home-screen widget asked to open; consumed by [App]. */
private val requestedDevice = mutableStateOf<Pair<String, String>?>(null)

/** The watch asked to open the Apps tab (batterysync://open/apps). */
private val requestedApps = mutableStateOf(false)

/** Counts "update is out" notification taps: each one opens the Devices tab at the top, where the update card is. */
private val requestedUpdates = mutableStateOf(0)

class MainActivity : ComponentActivity() {
    companion object {
        /** Extra on the "battery-sync X is out" notification: open the Devices tab at the top. */
        const val EXTRA_OPEN_UPDATES = "open_updates"
    }

    private val vm: AppViewModel by viewModels()

    private fun readWidgetRequest(intent: android.content.Intent?) {
        if (intent?.data?.let { it.scheme == "batterysync" && it.host == "open" && it.path == "/apps" } == true) requestedApps.value = true
        if (intent?.getBooleanExtra(EXTRA_OPEN_UPDATES, false) == true) {
            intent.removeExtra(EXTRA_OPEN_UPDATES)
            requestedUpdates.value++
        }
        val id = intent?.getStringExtra(WidgetIntents.EXTRA_DEVICE_ID) ?: return
        requestedDevice.value = id to (intent.getStringExtra(WidgetIntents.EXTRA_DEVICE_NAME) ?: id)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        readWidgetRequest(intent)
    }

    // The Mac link is held open (live notifications) only while the app is shown.
    override fun onStart() {
        super.onStart()
        com.rehansyed.batterysync.mac.MacSync.get(this).setForeground(true)
    }

    override fun onStop() {
        com.rehansyed.batterysync.mac.MacSync.get(this).setForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        MonitorService.start(this)
        readWidgetRequest(intent)
        setContent { BatterySyncTheme { OnboardingGate(vm) { App(vm) } } }
    }
}

private fun neededPermissions(): Array<String> = buildList {
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    if (Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
}.toTypedArray()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(vm: AppViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var stack by remember { mutableStateOf(listOf<Screen>(Screen.Devices)) }
    // The History tab's own model (one per activity): a device page's "Full history" selects its device there.
    val historyVm: HistoryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val screen = stack.last()
    fun push(s: Screen) { stack = stack + s }
    fun root(s: Screen) { stack = listOf(s) }
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }
    LaunchedEffect(requestedApps.value) {
        if (!requestedApps.value) return@LaunchedEffect
        requestedApps.value = false
        stack = listOf(Screen.Apps)
    }
    LaunchedEffect(requestedUpdates.value) {
        if (requestedUpdates.value > 0) stack = listOf(Screen.Devices)
    }
    LaunchedEffect(requestedDevice.value) {
        val (id, name) = requestedDevice.value ?: return@LaunchedEffect
        requestedDevice.value = null
        stack = listOf(Screen.Devices, if (id == BatteryReader.PHONE_ID) Screen.Phone else Screen.Device(id, name))
    }

    var missing by remember {
        mutableStateOf(neededPermissions().filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED })
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        missing = missing.filter { result[it] != true }
        MonitorService.requestPush(context, urgent = false)
    }

    val title = when (screen) {
        Screen.Devices -> "Devices"
        Screen.History -> "History"
        Screen.Alerts -> "Alerts"
        Screen.Settings -> "Settings"
        Screen.AllAlerts -> "Recent alerts"
        Screen.Phone -> "Phone"
        Screen.Health -> "Battery health"
        Screen.DataSource -> "Data source"
        Screen.HomeAssistant -> "Home Assistant"
        Screen.DataSettings -> "Data, units and charts"
        Screen.StatusCheck -> "Status check"
        Screen.Apps -> "Apps"
        Screen.Sessions, is Screen.SessionsFor -> "Sessions"
        Screen.Wear -> "Wear"
        Screen.AddMac -> "Add Mac"
        is Screen.Session -> sessionTitle(screen.id)
        is Screen.Device -> screen.name
    }
    val isRoot = screen == Screen.Devices || screen == Screen.Apps || screen == Screen.History || screen == Screen.Alerts

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    if (!isRoot) IconButton(onClick = { stack = stack.dropLast(1) }) {
                        Icon(painterResource(R.drawable.ic_bs_back), contentDescription = "Back")
                    }
                },
                actions = {
                    if (screen == Screen.Devices || screen == Screen.Alerts) IconButton(onClick = { push(Screen.Settings) }) {
                        Icon(painterResource(R.drawable.ic_bs_settings), contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            if (isRoot) NavigationBar {
                NavigationBarItem(screen == Screen.Devices, { root(Screen.Devices) },
                    { Icon(painterResource(R.drawable.ic_bs_devices), null) }, label = { Text("Devices") })
                NavigationBarItem(screen == Screen.Apps, { root(Screen.Apps) },
                    { Icon(painterResource(R.drawable.ic_bs_apps), null) }, label = { Text("Apps") })
                NavigationBarItem(screen == Screen.History, { root(Screen.History) },
                    { Icon(painterResource(R.drawable.ic_bs_history), null) }, label = { Text("History") })
                NavigationBarItem(screen == Screen.Alerts, { root(Screen.Alerts) },
                    { Icon(painterResource(R.drawable.ic_bs_bell), null) }, label = { Text("Alerts") })
            }
        },
    ) { padding ->
        val m = Modifier.padding(padding)
        androidx.compose.foundation.layout.Box(m) {
            when (screen) {
                Screen.Devices -> DevicesScreen(
                    vm,
                    onOpen = { s -> if (s.deviceId == BatteryReader.PHONE_ID) push(Screen.Phone) else push(Screen.Device(s.deviceId, s.name)) },
                    onStatusCheck = { push(Screen.StatusCheck) },
                    onDataSettings = { push(Screen.DataSettings) },
                    onHomeAssistant = { push(Screen.HomeAssistant) },
                    scrollToTop = requestedUpdates.value,
                    permissionBanner = if (missing.isEmpty()) null else ({
                        Banner(R.drawable.ic_bs_nearby, "Allow notifications and nearby devices to see your earbuds and get alerts.", "Allow") {
                            launcher.launch(missing.toTypedArray())
                        }
                    }),
                )
                Screen.History -> HistoryScreen(vm)
                Screen.Alerts -> AlertsScreen(vm) { push(Screen.AllAlerts) }
                Screen.AllAlerts -> AllAlertsScreen(vm)
                Screen.Settings -> SettingsScreen(vm, onDataSource = { push(Screen.DataSource) }, onDataSettings = { push(Screen.DataSettings) }, onStatusCheck = { push(Screen.StatusCheck) }, onAddMac = { push(Screen.AddMac) })
                Screen.Phone -> PhoneScreen(
                    vm,
                    onHealth = { push(Screen.Health) },
                    onSessions = { push(Screen.Sessions) },
                    onWear = { push(Screen.Wear) },
                    onHistory = { historyVm.select(BatteryReader.PHONE_ID); root(Screen.History) },
                )
                Screen.Sessions -> SessionsScreen(vm) { id -> push(Screen.Session(id)) }
                is Screen.SessionsFor -> SessionsScreen(vm, screen.subject) { id -> push(Screen.Session(id)) }
                Screen.Wear -> WearScreen()
                Screen.AddMac -> AddMacScreen(onDone = { stack = stack.dropLast(1) })
                is Screen.Session -> SessionScreen(screen.id)
                Screen.Health -> HealthScreen(vm)
                Screen.DataSource -> DataSourceScreen(vm, onHomeAssistant = { push(Screen.HomeAssistant) })
                Screen.HomeAssistant -> HomeAssistantScreen()
                Screen.StatusCheck -> StatusCheckScreen(
                    vm,
                    onDataSource = { push(Screen.DataSource) },
                    onOpenDevice = { s -> push(Screen.Device(s.deviceId, s.name)) },
                )
                Screen.DataSettings -> DataSettingsScreen(vm)
                // APPS TAB ROUTE: the Apps tab agent replaces this line with AppsTabScreen.
                Screen.Apps -> com.rehansyed.batterysync.perapp.AppsTabScreen(vm)
                is Screen.Device -> DeviceRoute(
                    vm, screen.id, onBack = { stack = stack.dropLast(1) },
                    nav = DeviceNav(
                        onHistory = { id -> historyVm.select(id); root(Screen.History) },
                        onSession = { id -> push(Screen.Session(id)) },
                        onAllCharges = { key -> push(Screen.SessionsFor(key)) },
                    ),
                )
            }
        }
    }
}
