package com.rehansyed.batterysync.shared

/** How a widget draws earbuds: one box per device, or one box per reporting part. */
enum class EarbudsMode(val key: String) {
    /** One box per earbuds device (the lower bud, as before). The default. */
    COMBINED("combined"),

    /** Left, Case, Right: one box per part that is reporting; parts not reporting are left out. */
    SPLIT("split");

    companion object {
        /** The mode stored under [key]; anything unknown (or null) is [COMBINED]. */
        fun parse(key: String?): EarbudsMode = entries.firstOrNull { it.key == key } ?: COMBINED
    }
}

/** Whether a widget draws the phone: only when there is room for it (the default), always, or never. */
enum class PhonePolicy(val key: String) {
    /** Phone first while everything fits; dropped first when devices need the room (its level is in the status bar). */
    WHEN_ROOM("room"),

    /** The phone keeps its slot and devices give way instead. */
    ALWAYS("always"),

    /** The phone is never drawn. */
    NEVER("never");

    companion object {
        /** The policy stored under [key]; anything unknown (or null) is [WHEN_ROOM]. */
        fun parse(key: String?): PhonePolicy = entries.firstOrNull { it.key == key } ?: WHEN_ROOM
    }
}

/** Which devices (other than the phone, which [PhonePolicy] governs) a widget may draw. */
sealed interface DeviceChoice {
    /** Every device allowed on widgets, most important first. The default. */
    data object Automatic : DeviceChoice

    /** Only the devices whose ids are in [ids] (possibly none), still in the widgets' priority order. */
    data class Chosen(val ids: Set<String>) : DeviceChoice

    /** This choice with each chosen id read as the lead of its link group ([DeviceLinks.leadOf]): a device chosen before it was linked is still the one drawn. */
    fun followingLinks(links: Map<String, String>): DeviceChoice = when (this) {
        Automatic -> this
        is Chosen -> if (links.isEmpty()) this else Chosen(ids.mapTo(LinkedHashSet()) { DeviceLinks.leadOf(it, links) })
    }

    /** Whether the device [deviceId] may be drawn under this choice. */
    fun allows(deviceId: String): Boolean = when (this) {
        Automatic -> true
        is Chosen -> deviceId in ids
    }
}

/** Everything one widget remembers (see [WidgetConfigStore]). */
data class WidgetSettings(
    val earbuds: EarbudsMode = EarbudsMode.COMBINED,
    val phone: PhonePolicy = PhonePolicy.WHEN_ROOM,
    val devices: DeviceChoice = DeviceChoice.Automatic,
)

/** Per-widget settings, keyed by the AppWidget id. */
interface WidgetConfigStore {
    /** The earbuds mode of widget [appWidgetId]; [EarbudsMode.COMBINED] until one is set. */
    fun earbudsMode(appWidgetId: Int): EarbudsMode

    fun setEarbudsMode(appWidgetId: Int, mode: EarbudsMode)

    /** The phone policy of widget [appWidgetId]; [PhonePolicy.WHEN_ROOM] until one is set. */
    fun phonePolicy(appWidgetId: Int): PhonePolicy

    fun setPhonePolicy(appWidgetId: Int, policy: PhonePolicy)

    /** The device choice of widget [appWidgetId]; [DeviceChoice.Automatic] until one is set. */
    fun deviceChoice(appWidgetId: Int): DeviceChoice

    fun setDeviceChoice(appWidgetId: Int, choice: DeviceChoice)

    /** All settings of [appWidgetId] at once. */
    fun settings(appWidgetId: Int): WidgetSettings =
        WidgetSettings(earbudsMode(appWidgetId), phonePolicy(appWidgetId), deviceChoice(appWidgetId))

    /** Stores all of [settings] for [appWidgetId]. */
    fun save(appWidgetId: Int, settings: WidgetSettings) {
        setEarbudsMode(appWidgetId, settings.earbuds)
        setPhonePolicy(appWidgetId, settings.phone)
        setDeviceChoice(appWidgetId, settings.devices)
    }

    /** Forgets every setting of [appWidgetId] (the widget was removed). */
    fun clear(appWidgetId: Int)
}

/** The minimal string store a [WidgetConfigStore] needs; the phone backs it with SharedPreferences. */
interface StringKeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/** [WidgetConfigStore] over any [StringKeyValue]: one key per setting per widget id; a default is stored as no key at all. */
class KeyValueWidgetConfig(private val kv: StringKeyValue) : WidgetConfigStore {
    private fun earbudsKey(id: Int) = "earbuds_$id"
    private fun phoneKey(id: Int) = "phone_$id"
    private fun devicesKey(id: Int) = "devices_$id"

    override fun earbudsMode(appWidgetId: Int): EarbudsMode = EarbudsMode.parse(kv.get(earbudsKey(appWidgetId)))

    override fun setEarbudsMode(appWidgetId: Int, mode: EarbudsMode) {
        // The default is stored as no key at all, so an untouched widget leaves nothing behind.
        if (mode == EarbudsMode.COMBINED) kv.remove(earbudsKey(appWidgetId)) else kv.put(earbudsKey(appWidgetId), mode.key)
    }

    override fun phonePolicy(appWidgetId: Int): PhonePolicy = PhonePolicy.parse(kv.get(phoneKey(appWidgetId)))

    override fun setPhonePolicy(appWidgetId: Int, policy: PhonePolicy) {
        if (policy == PhonePolicy.WHEN_ROOM) kv.remove(phoneKey(appWidgetId)) else kv.put(phoneKey(appWidgetId), policy.key)
    }

    override fun deviceChoice(appWidgetId: Int): DeviceChoice = decode(kv.get(devicesKey(appWidgetId)))

    override fun setDeviceChoice(appWidgetId: Int, choice: DeviceChoice) {
        when (choice) {
            DeviceChoice.Automatic -> kv.remove(devicesKey(appWidgetId))
            is DeviceChoice.Chosen -> kv.put(devicesKey(appWidgetId), encode(choice.ids))
        }
    }

    override fun clear(appWidgetId: Int) {
        kv.remove(earbudsKey(appWidgetId))
        kv.remove(phoneKey(appWidgetId))
        kv.remove(devicesKey(appWidgetId))
    }

    private companion object {
        const val CHOSEN_PREFIX = "chosen:"

        /** "chosen:" plus the ids, sorted, with "%" and "," escaped so any id round-trips. */
        fun encode(ids: Set<String>): String =
            CHOSEN_PREFIX + ids.sorted().joinToString(",") { it.replace("%", "%25").replace(",", "%2C") }

        fun decode(value: String?): DeviceChoice {
            if (value == null || !value.startsWith(CHOSEN_PREFIX)) return DeviceChoice.Automatic
            val body = value.removePrefix(CHOSEN_PREFIX)
            val ids = if (body.isEmpty()) emptySet() else body.split(',').map { it.replace("%2C", ",").replace("%25", "%") }.toSet()
            return DeviceChoice.Chosen(ids)
        }
    }
}
