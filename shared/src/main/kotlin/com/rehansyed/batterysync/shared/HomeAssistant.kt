package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.time.OffsetDateTime
import kotlin.math.roundToInt

/**
 * Home Assistant as a battery source: the pure rules behind the phone's HA client, poller and picker.
 *
 * The phone talks only to the user's own Home Assistant (REST `/api/...` with a long-lived access token, plus the
 * WebSocket registry lists for names and areas). Every ticked battery sensor becomes a device `ha:<entity_id>`,
 * or joins the phone's own row for the same Bluetooth device (see [btAddress]). Readings keep Home Assistant's
 * original timestamps.
 */
object HomeAssistant {
    /** Device id prefix of a Home Assistant device row. */
    const val ID_PREFIX = "ha:"

    /** How far back the first sync of a newly ticked sensor reads (Home Assistant's recorder keeps 10 days by default). */
    const val BACKFILL_MS = 10 * 24 * 3_600_000L

    /** Later syncs re-read history from a little before the last good sync, so a change between polls is not missed. */
    const val OVERLAP_MS = 5 * 60_000L

    fun deviceId(entityId: String): String = ID_PREFIX + entityId
    fun isHaDevice(deviceId: String): Boolean = deviceId.startsWith(ID_PREFIX)
    fun entityOf(deviceId: String): String? = deviceId.takeIf(::isHaDevice)?.removePrefix(ID_PREFIX)

    // ---- Address -------------------------------------------------------------------------------------------

    sealed interface UrlCheck {
        /** [baseUrl] is scheme://host[:port] with no path or trailing slash. */
        data class Ok(val baseUrl: String, val https: Boolean) : UrlCheck
        data class Bad(val message: String) : UrlCheck
    }

    /**
     * Validates what the user typed as the Home Assistant address and reduces it to its origin.
     * No scheme: http for a local or Tailscale name, https otherwise. Plain http is refused for an address on
     * the internet, because the token would cross it unencrypted.
     */
    fun checkUrl(input: String): UrlCheck {
        val raw = input.trim()
        if (raw.isEmpty()) return UrlCheck.Bad("Enter your Home Assistant address.")
        if (raw.any { it.isWhitespace() }) return UrlCheck.Bad("The address can't contain spaces.")
        val withScheme = if ("://" in raw) raw else {
            val host = raw.substringBefore('/').substringBefore('?').let(::hostOfAuthority)
            (if (isLocalHost(host)) "http://" else "https://") + raw
        }
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return UrlCheck.Bad("That doesn't look like a web address.")
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return UrlCheck.Bad("Use an address that starts with http:// or https://.")
        if (uri.rawUserInfo != null) return UrlCheck.Bad("Remove the user name from the address; the token is enough.")
        val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")?.removeSuffix(".")
        if (host.isNullOrEmpty()) return UrlCheck.Bad("The address has no host name.")
        val port = uri.port
        if (port != -1 && port !in 1..65535) return UrlCheck.Bad("The port must be between 1 and 65535.")
        if (scheme == "http" && !isLocalHost(host)) {
            return UrlCheck.Bad("Use https:// for an address on the internet, so the token is never sent unencrypted. Plain http works for local and Tailscale addresses.")
        }
        val hostPart = if (':' in host) "[$host]" else host
        val portPart = if (port == -1 || (scheme == "http" && port == 80) || (scheme == "https" && port == 443)) "" else ":$port"
        return UrlCheck.Ok("$scheme://$hostPart$portPart", scheme == "https")
    }

    private fun hostOfAuthority(authority: String): String {
        val a = authority.substringAfterLast('@')
        return if (a.startsWith("[")) a.substringAfter('[').substringBefore(']') else a.substringBefore(':')
    }

    /**
     * A host whose traffic stays on the user's own network or tailnet: private, loopback, link-local and
     * Tailscale (100.64.0.0/10, fd7a:115c:a1e0::/48) addresses, single-label names and the usual local suffixes
     * (.local, .lan, .home, .internal, .home.arpa) and Tailscale's MagicDNS (.ts.net).
     */
    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().removeSuffix(".").removePrefix("[").removeSuffix("]")
        if (h.isEmpty()) return false
        if (h == "localhost") return true
        val literal = ipLiteral(h)
        if (literal != null) {
            if (literal.isLoopbackAddress || literal.isSiteLocalAddress || literal.isLinkLocalAddress) return true
            val b = literal.address
            if (literal is Inet4Address) return (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64
            return (b[0].toInt() and 0xFE) == 0xFC // fc00::/7, includes Tailscale's fd7a:115c:a1e0::/48
        }
        if ('.' !in h) return true
        return LOCAL_SUFFIXES.any { h.endsWith(it) }
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".ts.net")

    /** Parses an IP literal without any DNS lookup; null for a host name. */
    private fun ipLiteral(h: String): InetAddress? {
        val v4 = h.split('.')
        val isV4 = v4.size == 4 && v4.all { p -> p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() <= 255 }
        val isV6 = ':' in h && h.all { it.isDigit() || it in 'a'..'f' || it == ':' || it == '.' || it == '%' }
        if (!isV4 && !isV6) return null
        return runCatching { InetAddress.getByName(h.substringBefore('%')) }.getOrNull()
    }

    /** [text] with every occurrence of [token] masked, for anything that might reach a log or the screen. */
    fun redact(text: String, token: String?): String =
        if (token.isNullOrEmpty() || token.length < 4) text else text.replace(token, "[token]")

    // ---- Errors --------------------------------------------------------------------------------------------

    enum class Problem { UNREACHABLE, UNKNOWN_HOST, TIMEOUT, TLS, CLEARTEXT, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, NOT_HOME_ASSISTANT, REDIRECT, SERVER, BAD_URL, NO_TOKEN }

    /** The sentence the user sees for a failed request. [host] is the address's host, [code] the HTTP status when there was one. */
    fun problemText(problem: Problem, host: String, code: Int? = null): String = when (problem) {
        Problem.UNKNOWN_HOST -> "Can't find $host. Check the address, and that this phone is on the same network or on Tailscale."
        Problem.UNREACHABLE -> "Home Assistant at $host didn't answer. Check that it's running and that this phone can reach it (home Wi-Fi or Tailscale)."
        Problem.TIMEOUT -> "Home Assistant at $host took too long to answer."
        Problem.TLS -> "The HTTPS certificate of $host isn't trusted by this phone. Use a trusted certificate (Nabu Casa, Let's Encrypt), install your own CA in Android settings, or use http:// on your local network."
        Problem.CLEARTEXT -> "This phone blocked plain http to $host. Use https://."
        Problem.UNAUTHORIZED -> "Home Assistant refused the token (401). Create a new long-lived access token in your Home Assistant profile and paste it again."
        Problem.FORBIDDEN -> "Home Assistant says this user may not read that (403). Use a token of a user with access to these entities."
        Problem.NOT_FOUND -> "There is no Home Assistant API at this address (404)."
        Problem.NOT_HOME_ASSISTANT -> "Something answered at $host, but it isn't the Home Assistant API."
        Problem.REDIRECT -> "$host sends battery-sync to another address. Enter the address Home Assistant itself uses (for example with https:// or its port)."
        Problem.SERVER -> "Home Assistant answered with an error${code?.let { " ($it)" } ?: ""}. Try again later."
        Problem.BAD_URL -> "The Home Assistant address isn't valid."
        Problem.NO_TOKEN -> "Paste a long-lived access token first."
    }

    /** Problem for an HTTP status that isn't a success. */
    fun problemFor(code: Int): Problem = when (code) {
        401 -> Problem.UNAUTHORIZED
        403 -> Problem.FORBIDDEN
        404 -> Problem.NOT_FOUND
        in 300..399 -> Problem.REDIRECT
        else -> Problem.SERVER
    }

    /** GET /api/ answers {"message": "API running."} with a valid token. */
    fun isApiRunning(body: String): Boolean =
        runCatching { (json.parseToJsonElement(body).jsonObject["message"] as? JsonPrimitive)?.contentOrNull }
            .getOrNull()?.trim()?.startsWith("API running") == true

    // ---- States --------------------------------------------------------------------------------------------

    /** One entity's state from /api/states, with the fields battery-sync uses. Times are epoch ms. */
    data class HaState(
        val entityId: String,
        val state: String,
        val friendlyName: String? = null,
        val deviceClass: String? = null,
        val unit: String? = null,
        val lastChangedMs: Long? = null,
        val lastUpdatedMs: Long? = null,
        /** Home Assistant 2024.3+: last time the integration reported, even an unchanged value. */
        val lastReportedMs: Long? = null,
    ) {
        val domain: String get() = entityId.substringBefore('.')
        val available: Boolean get() = state != UNAVAILABLE && state != UNKNOWN
        /** When Home Assistant last heard from the device: reported, else updated, else changed. */
        val readingAtMs: Long? get() = lastReportedMs ?: lastUpdatedMs ?: lastChangedMs
    }

    const val UNAVAILABLE = "unavailable"
    const val UNKNOWN = "unknown"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseTime(text: String?): Long? =
        text?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    fun parseState(obj: JsonObject): HaState? {
        val id = obj.str("entity_id") ?: return null
        val attrs = obj["attributes"] as? JsonObject
        return HaState(
            entityId = id,
            state = obj.str("state") ?: UNKNOWN,
            friendlyName = attrs?.str("friendly_name"),
            deviceClass = attrs?.str("device_class"),
            unit = attrs?.str("unit_of_measurement"),
            lastChangedMs = parseTime(obj.str("last_changed")),
            lastUpdatedMs = parseTime(obj.str("last_updated")),
            lastReportedMs = parseTime(obj.str("last_reported")),
        )
    }

    /** Parses the /api/states array; entries without an entity id are skipped. Throws on a body that isn't a JSON array. */
    fun parseStates(body: String): List<HaState> =
        json.parseToJsonElement(body).jsonArray.mapNotNull { (it as? JsonObject)?.let(::parseState) }

    /** Parses one /api/states/<entity_id> object. */
    fun parseOneState(body: String): HaState? = (json.parseToJsonElement(body) as? JsonObject)?.let(::parseState)

    /** A battery percentage sensor: sensor.*, device_class battery, unit % (or none), numeric or not available now. */
    fun isBatteryLevel(s: HaState): Boolean =
        s.domain == "sensor" && s.deviceClass == "battery" && (s.unit == null || s.unit == "%") &&
            (!s.available || s.state.toDoubleOrNull() != null)

    /** A "battery charging" binary sensor (on = charging). */
    fun isCharging(s: HaState): Boolean = s.domain == "binary_sensor" && s.deviceClass == "battery_charging"

    /** A "battery low" binary sensor (on = low): no level, so it can't be shown as a battery. */
    fun isLowOnly(s: HaState): Boolean = s.domain == "binary_sensor" && s.deviceClass == "battery"

    /** The level of a battery sensor state, 0..100; null when not available or not numeric. */
    fun level(state: String): Int? =
        state.toDoubleOrNull()?.takeIf { it.isFinite() }?.roundToInt()?.coerceIn(0, 100)

    fun chargeState(charging: HaState?): ChargeState = when (charging?.state) {
        "on" -> ChargeState.CHARGING
        "off" -> ChargeState.DISCHARGING
        else -> ChargeState.UNKNOWN
    }

    // ---- Registry ------------------------------------------------------------------------------------------

    data class RegEntity(val entityId: String, val deviceId: String?, val areaId: String?, val name: String?)
    data class RegDevice(
        val id: String, val name: String?, val nameByUser: String?, val areaId: String?, val connections: List<Pair<String, String>>,
        val manufacturer: String? = null, val model: String? = null,
    ) {
        val shownName: String? get() = nameByUser?.takeIf { it.isNotBlank() } ?: name?.takeIf { it.isNotBlank() }
    }

    /** Names and areas from the WebSocket registry lists; any part may be empty when Home Assistant refused it. */
    data class Registry(
        val entities: Map<String, RegEntity> = emptyMap(),
        val devices: Map<String, RegDevice> = emptyMap(),
        val areas: Map<String, String> = emptyMap(),
    ) {
        fun device(entityId: String): RegDevice? = entities[entityId]?.deviceId?.let(devices::get)

        /** The entity's own area, else its device's area. */
        fun area(entityId: String): String? {
            val e = entities[entityId]
            return (e?.areaId ?: device(entityId)?.areaId)?.let(areas::get)
        }
    }

    private fun JsonElement?.arr(): List<JsonObject> = (this as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    /** `config/entity_registry/list` result. */
    fun parseEntityRegistry(result: JsonElement?): Map<String, RegEntity> = result.arr().mapNotNull { o ->
        val id = o.str("entity_id") ?: return@mapNotNull null
        RegEntity(id, o.str("device_id"), o.str("area_id"), o.str("name") ?: o.str("original_name"))
    }.associateBy { it.entityId }

    /** `config/device_registry/list` result. */
    fun parseDeviceRegistry(result: JsonElement?): Map<String, RegDevice> = result.arr().mapNotNull { o ->
        val id = o.str("id") ?: return@mapNotNull null
        val connections = (o["connections"] as? JsonArray)?.mapNotNull { c ->
            val pair = (c as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            if (pair != null && pair.size == 2) pair[0] to pair[1] else null
        } ?: emptyList()
        RegDevice(id, o.str("name"), o.str("name_by_user"), o.str("area_id"), connections, o.str("manufacturer"), o.str("model"))
    }.associateBy { it.id }

    /** `config/area_registry/list` result: area id to name. */
    fun parseAreaRegistry(result: JsonElement?): Map<String, String> = result.arr().mapNotNull { o ->
        val id = o.str("area_id") ?: return@mapNotNull null
        id to (o.str("name") ?: id)
    }.toMap()

    /** The Bluetooth address Home Assistant's device registry gives for the entity's device, if any. */
    fun btAddress(registry: Registry?, entityId: String): String? =
        registry?.device(entityId)?.connections?.firstOrNull { it.first == "bluetooth" }?.second?.let(MacMerge::normalizeAddress)

    // ---- Picker --------------------------------------------------------------------------------------------

    /** One battery sensor the user can tick. [name] is what the device row will be called. */
    data class Candidate(
        val entityId: String,
        val name: String,
        val area: String?,
        val level: Int?,
        val available: Boolean,
        val readingAtMs: Long?,
        val chargingEntityId: String?,
        val btAddress: String?,
        /** The registry device's own name (not the user's rename), manufacturer and model: what [HaLinks] matches against. */
        val deviceName: String? = null,
        val manufacturer: String? = null,
        val model: String? = null,
    )

    data class Group(val title: String, val items: List<Candidate>)

    /** What the picker lists: battery sensors with their names, areas and charging sensors, and how many low-only sensors were left out. */
    data class Listing(val groups: List<Group>, val lowOnlyCount: Int, val grouped: Boolean) {
        val all: List<Candidate> get() = groups.flatMap { it.items }
    }

    const val NO_AREA = "No area"
    const val ALL_SENSORS = "Battery sensors"

    /** Name of a battery sensor's device: the registry's device name, else the friendly name without a trailing "battery". */
    fun baseName(s: HaState, registry: Registry?): String {
        registry?.device(s.entityId)?.shownName?.let { return it }
        val friendly = s.friendlyName?.trim().orEmpty().ifEmpty { s.entityId.substringAfter('.').replace('_', ' ') }
        val stripped = friendly.replace(BATTERY_SUFFIX, "").trim()
        return stripped.ifEmpty { friendly }
    }

    private val BATTERY_SUFFIX = Regex("""[\s_-]*battery(\s+level)?\s*$""", RegexOption.IGNORE_CASE)
    private val LEVEL_OBJECT_SUFFIX = Regex("""(_battery_level|_battery|_level)$""")
    private val CHARGING_OBJECT_SUFFIX = Regex("""(_battery_charging|_is_charging|_charging)$""")

    /** The charging sensor that belongs to [level]: the same registry device, else the same object id stem. */
    fun chargingFor(level: HaState, charging: List<HaState>, registry: Registry?): HaState? {
        val device = registry?.entities?.get(level.entityId)?.deviceId
        if (device != null) charging.firstOrNull { registry.entities[it.entityId]?.deviceId == device }?.let { return it }
        val stem = level.entityId.substringAfter('.').replace(LEVEL_OBJECT_SUFFIX, "")
        return charging.firstOrNull { it.entityId.substringAfter('.').replace(CHARGING_OBJECT_SUFFIX, "") == stem }
    }

    /**
     * The picker's list from /api/states and the registry (null when the WebSocket lists failed): grouped by area,
     * areas A to Z and "No area" last; without a registry one group by friendly name. Names shared by two sensors
     * get their area (or entity id) in front so every row in the app is distinct.
     */
    fun listing(states: List<HaState>, registry: Registry?): Listing {
        val levels = states.filter(::isBatteryLevel)
        val charging = states.filter(::isCharging)
        val lowOnly = states.filter(::isLowOnly).count { low ->
            val device = registry?.entities?.get(low.entityId)?.deviceId
            device == null || levels.none { registry.entities[it.entityId]?.deviceId == device }
        }
        val raw = levels.map { s ->
            val area = registry?.area(s.entityId)
            Candidate(
                entityId = s.entityId, name = baseName(s, registry), area = area,
                level = if (s.available) level(s.state) else null, available = s.available, readingAtMs = s.readingAtMs,
                chargingEntityId = chargingFor(s, charging, registry)?.entityId, btAddress = btAddress(registry, s.entityId),
                deviceName = registry?.device(s.entityId)?.shownName, manufacturer = registry?.device(s.entityId)?.manufacturer,
                model = registry?.device(s.entityId)?.model,
            )
        }
        val dupes = raw.groupBy { it.name.lowercase() }.filterValues { it.size > 1 }.keys
        val named = raw.map { c ->
            if (c.name.lowercase() !in dupes) c
            else c.copy(name = "${c.area ?: c.entityId.substringAfter('.')} · ${c.name}")
        }
        val grouped = registry != null && registry.entities.isNotEmpty()
        val groups = if (!grouped) {
            if (named.isEmpty()) emptyList() else listOf(Group(ALL_SENSORS, named.sortedBy { it.name.lowercase() }))
        } else {
            named.groupBy { it.area ?: NO_AREA }
                .map { (title, items) -> Group(title, items.sortedBy { it.name.lowercase() }) }
                .sortedWith(compareBy<Group> { it.title == NO_AREA }.thenBy { it.title.lowercase() })
        }
        return Listing(groups, lowOnly, grouped)
    }

    // ---- What the user ticked ------------------------------------------------------------------------------

    /** One ticked battery sensor, kept on the phone. */
    @Serializable
    data class Selection(
        val entityId: String,
        val name: String,
        val chargingEntityId: String? = null,
        /** When the device is also a Bluetooth device the phone may see itself. */
        val btAddress: String? = null,
        /** True once the first sync has read the recent history. */
        val backfilled: Boolean = false,
        /**
         * The device battery-sync already has that this sensor is the same as (`phone`, `watch`, a Bluetooth address, `mac:<id>`): its
         * readings then fill that device's gaps as a secondary source and the sensor has no row of its own ([HaFill]). Null = its own row.
         */
        val linkedDeviceId: String? = null,
        /**
         * The registry device's model text ("Reolink Video Doorbell Battery"), kept so the sensor's own row can say which model it is and the
         * built-in spec lookup ([DeviceSpecTable]) can find its rated figures. Null when the registry has none, or until it has been read once.
         */
        val model: String? = null,
    ) {
        /** Where this sensor's readings are stored: the linked device, else its own `ha:<entity_id>` row. */
        val ownRowId: String get() = deviceId(entityId)
    }

    fun selectionOf(c: Candidate, linkedDeviceId: String? = null): Selection =
        Selection(c.entityId, c.name, c.chargingEntityId, c.btAddress, linkedDeviceId = linkedDeviceId, model = c.model?.trim()?.takeIf { it.isNotEmpty() })

    /** Every entity a sync reads for [selections]: the battery sensors and their charging sensors. */
    fun entitiesToRead(selections: List<Selection>): List<String> =
        selections.flatMap { listOfNotNull(it.entityId, it.chargingEntityId) }.distinct()

    // ---- Current reading -----------------------------------------------------------------------------------

    /**
     * The device state after a poll. Not available in Home Assistant: the last level stays, shown as not connected, with
     * the time of the last good reading. Null when there is no level at all yet.
     */
    fun toState(id: String, name: String, level: HaState, charging: HaState?, existing: BatteryState?, checkedAtMs: Long? = null, model: String? = null): BatteryState? {
        val now = if (level.available) level(level.state) else null
        val at = level.readingAtMs ?: return null
        if (now == null) {
            val old = existing ?: return null
            return old.copy(name = name, connected = false, model = model ?: old.model)
        }
        return BatteryState(
            deviceId = id, name = name, kind = existing?.kind?.takeIf { it != DeviceKind.OTHER } ?: Protocol.kindFromName(name), // a stored OTHER re-guesses: it may predate a kind
            level = now, chargeState = chargeState(charging), connected = true, timestampMs = at, haCheckedAtMs = checkedAtMs,
            // The registry's model of the sensor's device (a stored one stays when this poll has none): the spec lookup finds the maker's figures by it.
            model = model ?: existing?.model,
        )
    }

    // ---- History -------------------------------------------------------------------------------------------

    data class Point(val atMs: Long, val state: String)

    /** One history row to store, at Home Assistant's original time. */
    data class Row(val atMs: Long, val level: Int, val chargeState: ChargeState)

    /**
     * Parses /api/history/period with `minimal_response`: an array per entity, where only the first item carries the
     * entity id and later items only `state` and `last_changed`. Points are sorted by time.
     */
    fun parseHistory(body: String): Map<String, List<Point>> {
        val out = mutableMapOf<String, MutableList<Point>>()
        val outer = json.parseToJsonElement(body) as? JsonArray ?: return emptyMap()
        for (series in outer) {
            val items = (series as? JsonArray)?.mapNotNull { it as? JsonObject } ?: continue
            val id = items.firstOrNull()?.str("entity_id") ?: continue
            val list = out.getOrPut(id) { mutableListOf() }
            for (o in items) {
                val at = parseTime(o.str("last_changed")) ?: parseTime(o.str("last_updated")) ?: continue
                list += Point(at, o.str("state") ?: continue)
            }
        }
        return out.mapValues { (_, v) -> v.sortedBy { it.atMs } }
    }

    /**
     * History rows for one device from its level points and its charging sensor's points: one row at every moment
     * either changed, with the level and charging state at that moment. Points not after [afterMs] are skipped (the
     * history API repeats the state at the window's start), unless [keepStart] (the first backfill).
     */
    fun rows(levels: List<Point>, charging: List<Point>?, afterMs: Long, keepStart: Boolean = false): List<Row> {
        val times = (levels.map { it.atMs } + charging.orEmpty().map { it.atMs }).distinct().sorted()
        return times.mapNotNull { t ->
            if (t <= afterMs && !(keepStart && t == afterMs)) return@mapNotNull null
            // A level that is unavailable at t (or not numeric) stores nothing until it is back.
            val lv = levels.lastOrNull { it.atMs <= t }?.state?.let(::level) ?: return@mapNotNull null
            val ch = when (charging?.lastOrNull { it.atMs <= t }?.state) { "on" -> ChargeState.CHARGING; "off" -> ChargeState.DISCHARGING; else -> ChargeState.UNKNOWN }
            Row(t, lv, ch)
        }
    }

    /**
     * Rows from a poll's current states: the value at its last change, and a repeat at the last report when
     * [ReadingStoreRule] says the identical row is due again (so a steady battery still has points).
     * [last] is the device's newest stored row (time, level, charge state name).
     */
    fun currentRows(level: HaState, charging: HaState?, last: Triple<Long, Int, String>?): List<Row> {
        if (!level.available) return emptyList()
        val lv = level(level.state) ?: return emptyList()
        val ch = chargeState(charging)
        val changedAt = listOfNotNull(level.lastChangedMs, charging?.lastChangedMs).maxOrNull() ?: return emptyList()
        val out = mutableListOf(Row(changedAt, lv, ch))
        val reportedAt = level.lastReportedMs
        if (reportedAt != null && reportedAt > changedAt) {
            val prev = listOfNotNull(last, Triple(changedAt, lv, ch.name)).maxByOrNull { it.first }!!
            if (ReadingStoreRule.shouldStore(prev.first, prev.second, prev.third, lv, ch.name, reportedAt)) out += Row(reportedAt, lv, ch)
        }
        return out
    }

    /** [rows] minus any time already stored for the device ([storedTimes]) and duplicate times, oldest first. */
    fun fresh(rows: List<Row>, storedTimes: Set<Long>): List<Row> =
        rows.filter { it.atMs !in storedTimes }.distinctBy { it.atMs }.sortedBy { it.atMs }

    /** Where the next history read starts: 10 days back for a new sensor, else a little before the last good sync. */
    fun historyStart(selection: Selection, lastOkMs: Long, nowMs: Long): Long =
        if (!selection.backfilled || lastOkMs <= 0L) nowMs - BACKFILL_MS
        else maxOf(nowMs - BACKFILL_MS, lastOkMs - OVERLAP_MS)
}
