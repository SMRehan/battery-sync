package com.rehansyed.batterysync.shared

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

/**
 * Wear OS Data Layer contract shared by the phone and watch apps.
 *
 * Every payload is a JSON blob stored under [KEY_PAYLOAD] in a DataItem. JSON keeps the
 * protocol versionable: unknown keys are ignored, so an older watch app keeps working
 * with a newer phone app and the other way round.
 */
object Protocol {
    /** Capability the phone app advertises (see res/values/wear.xml). */
    const val CAPABILITY_PHONE = "battery_sync_phone"

    /** Capability the watch app advertises. */
    const val CAPABILITY_WEAR = "battery_sync_wear"

    /** Phone → watch: the phone's own battery. Written urgent on charge-state change. */
    const val PATH_PHONE_BATTERY = "/bs/phone-battery"

    /** Phone → watch: every other device the phone knows about (non-urgent). */
    const val PATH_DEVICES = "/bs/devices"

    /** Watch → phone: the watch's own battery. */
    const val PATH_WATCH_BATTERY = "/bs/watch-battery"

    /** Watch → phone: Bluetooth devices paired to the watch, with levels (same payload as [PATH_DEVICES]). */
    const val PATH_WATCH_DEVICES = "/bs/watch-devices"

    /** Watch → phone: request an immediate re-send (message, not a DataItem). */
    const val PATH_REQUEST_REFRESH = "/bs/request-refresh"

    /** Watch → phone: per-app foreground time and battery on the watch for 24 h and 7 d (non-urgent, at most hourly). */
    const val PATH_WATCH_APPS = "/bs/watch-apps"

    /** Phone → watch: ask for a fresh [PATH_WATCH_APPS] now (message, not a DataItem). */
    const val PATH_REQUEST_WATCH_APPS = "/bs/request-watch-apps"

    /** [PATH_WATCH_APPS] also carries a string array under this key: `package@versionCode` for every app in the summaries (no images). */
    const val KEY_APP_VERSIONS = "versions"

    /** Phone → watch: the `package@versionCode` entries (one per line) whose icons the phone is missing (message). */
    const val PATH_ICONS_REQUEST = "/bs/icons-request"

    /**
     * Watch → phone: the reply, once per request: a DataItem whose DataMap holds one 96 px PNG Asset per
     * `icon:<pkg>@<versionCode>`, a string array [KEY_ICONS_NONE] of requested entries with no icon, and a
     * timestamp "t" so that identical replies are still delivered.
     */
    const val PATH_WATCH_ICONS = "/bs/watch-icons"
    const val KEY_ICONS_NONE = "none"

    /** Phone → watch: ring and vibrate the watch (message; payload [FIND_START] or [FIND_STOP]). */
    const val PATH_FIND_WATCH = "/bs/find-watch"
    const val FIND_START = "start"
    const val FIND_STOP = "stop"

    /** How long the watch rings before stopping by itself. */
    const val FIND_WATCH_MS = 30_000L

    /** Phone → watch: send your backup (message; payload is the request id). */
    const val PATH_WATCH_BACKUP = "/bs/watch-backup"

    /** Watch → phone: the reply, a DataItem with [KEY_BACKUP_ID], [KEY_BACKUP_TIME] and the zip as the [KEY_BACKUP_BLOB] asset. */
    const val PATH_WATCH_BACKUP_DATA = "/bs/watch-backup-data"

    /** Phone → watch: restore this zip (DataItem, same keys). The watch writes the files and restarts its process. */
    const val PATH_WATCH_RESTORE = "/bs/watch-restore"
    const val KEY_BACKUP_BLOB = "blob"
    const val KEY_BACKUP_ID = "id"
    const val KEY_BACKUP_TIME = "t"

    /** A restore request older than this is ignored (a stale DataItem must never overwrite data later). */
    const val RESTORE_MAX_AGE_MS = 10 * 60_000L

    /**
     * Phone → watch: settings the phone owns for the watch, as [ChargingRotation.WatchSettings] JSON under
     * [KEY_PAYLOAD] (the charging screen turn). A DataItem, so a watch that was away reads it when it is back.
     */
    const val PATH_WATCH_SETTINGS = "/bs/watch-settings"

    const val KEY_PAYLOAD = "payload"

    /**
     * Watch → phone ([PATH_WATCH_BATTERY]): epoch ms at which the watch sent this report. Added so that every periodic
     * report is a changed DataItem and gets delivered even when nothing else changed; a missing key (an older watch)
     * is ignored by the phone.
     */
    const val KEY_SENT_AT = "sentAt"

    /**
     * Watch → phone: the watch's offline backlog, one batch (at most [WatchBacklog.MAX_BATCH] readings, oldest first) as a DataItem
     * holding the compact record text of [WatchBacklog.encode] as UTF-8 bytes under [KEY_PAYLOAD], the cursor the batch was built
     * from under [KEY_BACKLOG_AFTER] (every record is newer than it) and [KEY_SENT_AT]. Not JSON on purpose: 500 records stay far
     * below the 100 KB DataItem limit. The phone stores the readings under their original times, deletes the item and answers
     * with [PATH_WATCH_BACKLOG_ACK]. An older phone ignores the path.
     */
    const val PATH_WATCH_BACKLOG = "/bs/watch-backlog"
    const val KEY_BACKLOG_AFTER = "after"

    /** Phone → watch: the phone's cursor ([KEY_BACKLOG_ACK], epoch ms of the newest watch reading it holds without a gap); [KEY_SENT_AT] makes every ack a changed item. */
    const val PATH_WATCH_BACKLOG_ACK = "/bs/watch-backlog-ack"
    const val KEY_BACKLOG_ACK = "ack"

    /**
     * Watch → phone: where the watch is with an update the phone sent (message, UTF-8 JSON [UpdateStatusMessage]):
     * RECEIVED, INSTALLING, INSTALLED (with the new version name) or FAILED (with a short reason). An older phone ignores it.
     */
    const val PATH_UPDATE_STATUS = "/bs/update-status"

    /** Bumped when a payload changes incompatibly. */
    const val VERSION = 1

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** Serialises a [BatteryState] to the bytes stored in a DataItem (kinds an older build lacks go out as OTHER, see [forWire]). */
    fun encode(state: BatteryState): ByteArray = json.encodeToString(forWire(state)).encodeToByteArray()

    /** Parses bytes written by [encode]; returns null for corrupt or foreign data. */
    fun decodeState(bytes: ByteArray): BatteryState? =
        runCatching { fromWire(json.decodeFromString<BatteryState>(bytes.decodeToString())) }.getOrNull()

    /** Serialises a list of device states for [PATH_DEVICES] (kinds an older build lacks go out as OTHER, see [forWire]). */
    fun encodeDevices(states: List<BatteryState>): ByteArray =
        json.encodeToString(DeviceList(states.map(::forWire))).encodeToByteArray()

    /**
     * Kinds the released watch and phone builds (up to 0.1.11) can't decode. Their DeviceKind is a plain enum, so one unknown
     * name fails the whole payload: [decodeDevices] there returns an empty list and every device disappears. A watch updates
     * separately from the phone, so these go over the Data Layer as OTHER. KEYBOARD and MOUSE also carry their real name in
     * [BatteryState.kindDetail] (an unknown key, ignored by old builds), which [fromWire] restores; LAPTOP stays plain OTHER
     * on the watch, as it was before.
     */
    private val NOT_IN_OLD_BUILDS = setOf(DeviceKind.LAPTOP, DeviceKind.KEYBOARD, DeviceKind.MOUSE)
    private val SENT_AS_DETAIL = setOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE)

    /** The state as it goes over the Data Layer: a kind older builds lack becomes OTHER (with [BatteryState.kindDetail] for keyboard and mouse). */
    fun forWire(state: BatteryState): BatteryState = when (state.kind) {
        in SENT_AS_DETAIL -> state.copy(kind = DeviceKind.OTHER, kindDetail = state.kind.name)
        in NOT_IN_OLD_BUILDS -> state.copy(kind = DeviceKind.OTHER, kindDetail = null)
        else -> state.copy(kindDetail = null)
    }

    /** The state as read from the Data Layer: OTHER with a known [BatteryState.kindDetail] gets that kind back; the detail is dropped. */
    fun fromWire(state: BatteryState): BatteryState {
        val detail = state.kindDetail ?: return state
        val kind = DeviceKind.entries.firstOrNull { it.name == detail }
        return state.copy(kind = if (state.kind == DeviceKind.OTHER && kind != null) kind else state.kind, kindDetail = null)
    }

    /** Serialises the watch's paired devices for [PATH_WATCH_DEVICES]. */
    fun encodeWatchDevices(states: List<BatteryState>): ByteArray = encodeDevices(states)

    /** Parses bytes written by [encodeWatchDevices]. */
    fun decodeWatchDevices(bytes: ByteArray): List<BatteryState> = decodeDevices(bytes)

    /** Serialises the watch's per-app summaries for [PATH_WATCH_APPS], truncated to [WatchAppsLogic.MAX_BYTES]. */
    fun encodeWatchApps(summaries: List<WatchAppsSummary>): ByteArray =
        json.encodeToString(WatchAppsPayload(WatchAppsLogic.fit(summaries))).encodeToByteArray()

    /** Parses bytes written by [encodeWatchApps]; empty for corrupt or foreign data. */
    fun decodeWatchApps(bytes: ByteArray): List<WatchAppsSummary> =
        runCatching { json.decodeFromString<WatchAppsPayload>(bytes.decodeToString()).summaries }.getOrDefault(emptyList())

    /** Guesses a device kind from its name, for devices without a Bluetooth class (the watch's list). */
    fun kindFromName(name: String): DeviceKind {
        val n = name.lowercase()
        return when {
            BUDS_WORDS.any { it in n } -> DeviceKind.EARBUDS
            "pen" in n.split(' ', '-', '_') || "stylus" in n -> DeviceKind.STYLUS
            CONTROLLER_WORDS.any { it in n } -> DeviceKind.CONTROLLER
            HEADPHONE_WORDS.any { it in n } -> DeviceKind.HEADPHONES
            SPEAKER_WORDS.any { it in n } -> DeviceKind.SPEAKER
            n.startsWith("car ") || n.endsWith(" car") || "carplay" in n -> DeviceKind.CAR
            // Checked after every older rule so that no name that matched before changes kind ("Car keys" stays CAR).
            KEYBOARD_WORDS.any { it in n } -> DeviceKind.KEYBOARD
            MOUSE_WORDS.any { it in n } -> DeviceKind.MOUSE
            else -> DeviceKind.OTHER
        }
    }

    /**
     * Keyboard or mouse from a Bluetooth class of device: major class PERIPHERAL (0x0500) with the keyboard (0x40) or pointing
     * (0x80) minor bit; both bits (a keyboard with a touchpad) count as a keyboard. Null for any other class. [deviceClass] is
     * `BluetoothClass.getDeviceClass()` (major and minor bits).
     */
    fun kindFromPeripheralClass(deviceClass: Int): DeviceKind? {
        if (deviceClass and 0x1F00 != 0x0500) return null
        return when (deviceClass and 0xC0) {
            0x40, 0xC0 -> DeviceKind.KEYBOARD
            0x80 -> DeviceKind.MOUSE
            else -> null
        }
    }

    private val BUDS_WORDS = listOf("buds", "pods", "earbud", "earfun", "wf-", "tws")
    private val CONTROLLER_WORDS = listOf("controller", "gamepad", "joy-con", "dualsense", "dualshock", "xbox")
    private val HEADPHONE_WORDS = listOf("headphone", "headset", "wh-", "xm4", "xm5", "airpods max", "quietcomfort")
    private val SPEAKER_WORDS = listOf("speaker", "soundbar", "boombox", "jbl", "flip", "charge 5")
    // Not a bare "keys": that is how item trackers are named ("House keys"). Logitech's keyboards are named "... Keys".
    private val KEYBOARD_WORDS = listOf("keyboard", "keychron", "mx keys", "pop keys", "keys-to-go")
    private val MOUSE_WORDS = listOf("mouse", "mx master", "mx anywhere", "trackpad", "trackball")

    /** Parses bytes written by [encodeDevices]. */
    fun decodeDevices(bytes: ByteArray): List<BatteryState> =
        runCatching { json.decodeFromString<DeviceList>(bytes.decodeToString()).devices.map(::fromWire) }.getOrDefault(emptyList())
}

@Serializable
private data class DeviceList(val devices: List<BatteryState>)

/**
 * The kind of device a battery belongs to; drives icons and which fields are meaningful.
 *
 * Decoded leniently ([DeviceKindSerializer]): a name this build doesn't know reads as OTHER instead of failing the whole
 * payload, so stored data and payloads from a newer build stay readable. Add new kinds at the end and list them in
 * [Protocol.forWire] so builds before this serializer get OTHER.
 */
@Serializable(with = DeviceKindSerializer::class)
enum class DeviceKind { PHONE, WATCH, EARBUDS, HEADPHONES, SPEAKER, CAR, CONTROLLER, STYLUS, OTHER, LAPTOP, KEYBOARD, MOUSE }

/** [DeviceKind] as its name; an unknown name decodes as [DeviceKind.OTHER]. */
object DeviceKindSerializer : KSerializer<DeviceKind> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("com.rehansyed.batterysync.shared.DeviceKind", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: DeviceKind) = encoder.encodeString(value.name)
    override fun deserialize(decoder: Decoder): DeviceKind = decoder.decodeString().let { n -> DeviceKind.entries.firstOrNull { it.name == n } } ?: DeviceKind.OTHER
}

/** Charging state as the user should see it. */
@Serializable
enum class ChargeState { CHARGING, DISCHARGING, FULL, NOT_CHARGING, UNKNOWN }

/**
 * A point-in-time battery reading for one device, as exchanged between phone and watch.
 *
 * @property deviceId stable id: "phone", "watch" or a Bluetooth address.
 * @property level battery percentage 0..100.
 * @property currentMa instantaneous current in mA, positive while charging; null if unknown.
 * @property temperatureC battery temperature in °C; null if the device does not report it.
 * @property healthPct estimated state of health 0..100; null until enough data exists.
 * @property minutesToTarget minutes until full (charging) or until the low level (discharging).
 * @property timestampMs wall-clock time the reading was taken on the source device.
 */
@Serializable
data class BatteryState(
    val version: Int = Protocol.VERSION,
    val deviceId: String,
    val name: String,
    val kind: DeviceKind,
    val level: Int,
    val chargeState: ChargeState,
    val currentMa: Int? = null,
    val temperatureC: Float? = null,
    val voltageMv: Int? = null,
    val healthPct: Float? = null,
    val minutesToTarget: Int? = null,
    val connected: Boolean = true,
    val timestampMs: Long,
    /** Earbuds only: per-part levels, when the source reports them (privileged route). */
    val leftLevel: Int? = null,
    val rightLevel: Int? = null,
    val caseLevel: Int? = null,
    /** Earbuds only: charging flags per part from the privileged route; null when unknown or when the part has no level (the flag is then meaningless). */
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
    /** When the per-part values above were read from the collector; they expire after [BudsMerge.PARTS_MAX_AGE_MS]. */
    val partsAtMs: Long? = null,
    /**
     * Earbuds only: the last level each part was seen at and when, kept after the part stops being
     * reported (a lost or in-ear bud) so the UI can say "not seen · 2h ago, last 64%". Unlike
     * the current levels above these never expire; null until a part has been seen.
     */
    val lastLeftLevel: Int? = null,
    val lastRightLevel: Int? = null,
    val lastCaseLevel: Int? = null,
    val leftSeenMs: Long? = null,
    val rightSeenMs: Long? = null,
    val caseSeenMs: Long? = null,
    /** Next prediction as short text for watch surfaces, e.g. "30% at 23:40". */
    val nextPrediction: String? = null,
    /** Phone only, while charging live: when it will be full (see [ChargeEta]); null while holding, at 100 % or before an estimate exists. */
    val fullAtMs: Long? = null,
    /** True while the full time carries "~" (fewer than three full charges seen). */
    val fullApprox: Boolean = true,
    /**
     * Watch only: the battery-sync build installed on the watch, so the phone offers
     * "Send to watch" only when a release is newer. Null from builds before 0.2.
     */
    val appVersionCode: Long? = null,
    val appVersionName: String? = null,
    /** Watch only: capacity in mAh measured from full charges (see [WatchHealth]); null until measured. */
    val capacityMah: Double? = null,
    /** Watch only: how many full charges [capacityMah] averages. */
    val capacitySamples: Int? = null,
    /**
     * Latest reading of the level or parts from any source, link or not: a Bluetooth reading, an
     * Automate or Shizuku payload (Fast Pair broadcasts reach the phone with no audio link). Null until
     * a reading that arrived without the link was stored. [timestampMs] stays the last link reading.
     */
    val readingAtMs: Long? = null,
    /**
     * Watch only (sideload build): whether Android lets the watch app install updates (the one-time adb
     * grant, see [UpdateRules.ALLOW_INSTALLS_COMMAND]), so the phone shows the command only when needed. Null otherwise.
     */
    val appInstallAllowed: Boolean? = null,
    /**
     * Where each shown value came from when the Mac companion took part ([MacMerge]): keys level, left, right, case,
     * leftCharging, rightCharging, caseCharging; values [MacMerge.SRC_PHONE] or [MacMerge.SRC_MAC]. Null = every value is the phone's.
     */
    val valueSources: Map<String, String>? = null,
    /** True for a device only the Mac sees (and the Mac itself): nothing on it comes from the phone's own Bluetooth link. */
    val fromMac: Boolean = false,
    /**
     * Watch only: whether the watch app may turn the display for the charging screen (the one-time adb
     * grant, see [ChargingRotation]). Null from builds without the feature.
     */
    val chargingRotationAllowed: Boolean? = null,
    /**
     * Watch only: whether the watch app is exempt from battery optimisation ([ChargingRotation.ALLOW_BACKGROUND_COMMAND]),
     * which every charging screen turn needs (the keep-alive service, and Auto's accelerometer read). Name kept for compatibility.
     */
    val chargingAutoAllowed: Boolean? = null,
    /** Watch only: quarter turns clockwise the watch has applied for the charging screen right now; null when not turned. */
    val chargingTurns: Int? = null,
    /**
     * The product or model text ("Pixel Buds Pro 2", "Google Pixel Watch 2") when [name] is the owner's own alias
     * ("SMR's Pixel Buds Pro 2"); see [DeviceNaming]. Null when there is no separate model to show. Builds before
     * 0.1.3 do not know the key and ignore it, and a state without it decodes with null.
     */
    val model: String? = null,
    /**
     * True when [name] was read from the phone's Bluetooth alias (`BluetoothDevice.getAlias()`, the name the owner sees in Android's
     * settings). A source that cannot see that alias (the watch app's report, the collector, the Mac) then never replaces the title;
     * see [DeviceNaming.mergeNames]. Null when unknown; older builds ignore the key.
     */
    val aliasFromBluetooth: Boolean? = null,
    /**
     * Signed % of battery per hour the level is moving at, from successive level readings ([RateEstimator]): negative while
     * draining, positive while charging. Null when unknown. Shown by [RateText] as "≈ −4 %/h". Older builds ignore the key.
     */
    val drainPctPerHour: Double? = null,
    /** True (the default) when [drainPctPerHour] is an estimate from level readings; false when the source measured it. */
    val rateEstimated: Boolean = true,
    /** Epoch ms of the newest reading behind [drainPctPerHour]; the estimate goes stale [RateEstimator.STALE_MS] after it. */
    val rateAtMs: Long? = null,
    /**
     * Mac only ([MacMerge.macState]): the battery's charge cycles, design and full charge capacity in mAh and the condition macOS
     * reports ("Normal", "Service Recommended"), as the Mac read them from IOKit. Null when unknown; older builds ignore the keys.
     */
    val cycleCount: Int? = null,
    val designCapacityMah: Int? = null,
    val fullCapacityMah: Int? = null,
    val batteryCondition: String? = null,
    /** Mac only: the connected adapter's rating in W and what the whole Mac draws in W; null when unknown or on battery. */
    val adapterWatts: Int? = null,
    val systemPowerW: Float? = null,
    /**
     * Which Mac supplied this row (a device only a Mac sees, a `mac:<id>` row) or the level of a merged row ([MacMerge]): its id and
     * name, and whether it is a desktop Mac (no battery, e.g. a Mac mini). Null when no Mac took part. Older builds ignore the keys.
     */
    val viaMacId: String? = null,
    val viaMacName: String? = null,
    val viaMacDesktop: Boolean? = null,
    /** Other paired Macs that also report this device (id to name), besides [viaMacId]: what "also seen by Mac mini" says. */
    val alsoMacs: Map<String, String>? = null,
    /** Vendor and product ID of a device only a Mac sees, when the Mac knew them (relayed on so another Mac can match the device). */
    val vendorId: Int? = null,
    val productId: Int? = null,
    /**
     * When battery-sync last read this device's value from Home Assistant successfully (a Home Assistant row, or a linked device
     * whose level Home Assistant supplied, see [HaFill]). Home Assistant's own reading time can be hours old for a sensor that
     * rarely changes while the sync was a minute ago: freshness counts the later of the two ([DisplayRules.readingMs]).
     * Null for everything else; older builds ignore the key.
     */
    val haCheckedAtMs: Long? = null,
    /**
     * Data Layer only: the real kind name when [kind] went out as OTHER for older builds ([Protocol.forWire]); [Protocol.fromWire]
     * puts it back into [kind] and clears it. Null everywhere else, including stored rows.
     */
    val kindDetail: String? = null,
    /**
     * The icon the user picked for this device ([DeviceIcon.key]); null = the icon of [kind]. Set on the phone's device view
     * ([DeviceLinks.apply]) and carried to the watch and the Mac, so a doorbell icon is the same everywhere. Older builds ignore the key;
     * a build that does not know the key's icon draws the kind's ([DeviceIcon.resolve]).
     */
    val icon: String? = null,
) {
    val isCharging: Boolean get() = chargeState == ChargeState.CHARGING || chargeState == ChargeState.FULL
}
