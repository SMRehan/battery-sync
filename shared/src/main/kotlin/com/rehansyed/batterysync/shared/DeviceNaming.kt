package com.rehansyed.batterysync.shared

/**
 * What a device is called and what model it is.
 *
 * The title is the owner's Bluetooth alias ("SMR's Pixel Buds Pro 2") when there is one; the model
 * ("Pixel Buds Pro 2") is the secondary line. Android's `BluetoothDevice.getAlias()` returns the system name when no
 * alias was set, so the two often carry the same text, and then only the title is shown.
 */
object DeviceNaming {
    /** [name] is the title, [model] the secondary line (null when there is nothing different to say). */
    data class Names(val name: String, val model: String?)

    /** Letters and digits only, lower case: "SMR's Watch", "smrs watch" and "SMRs-Watch" are the same text. */
    internal fun key(text: String): String = buildString { for (c in text) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }

    /** Whether [a] and [b] read as the same text (case, spacing and punctuation ignored). */
    fun sameText(a: String, b: String): Boolean = key(a) == key(b)

    /**
     * The title and model for a device.
     *
     * @param alias the owner's alias (`getAlias()`), may equal the system name or be blank
     * @param systemName the name the device reports about itself (`getName()`)
     * @param reportedModel a product or model text a source reported explicitly (wins over [systemName] as the model)
     * @param fallback used as the title when neither text exists (for example the address)
     *
     * A non-blank alias is the title. The model is [reportedModel] (else [systemName]) unless it reads the same as the
     * title. With no alias the title is the model text and there is no separate model line.
     */
    fun resolve(alias: String?, systemName: String?, reportedModel: String? = null, fallback: String? = null): Names {
        val a = alias?.trim()?.takeIf { it.isNotEmpty() }
        val product = (reportedModel ?: systemName)?.trim()?.takeIf { it.isNotEmpty() }
            ?: systemName?.trim()?.takeIf { it.isNotEmpty() }
        if (a != null) return Names(a, product?.takeIf { !sameText(it, a) })
        return Names(product ?: fallback?.trim()?.takeIf { it.isNotEmpty() } ?: "", null)
    }

    /** The text to look the rated battery life up by: the model when it names a known earbuds model, else the title. */
    fun ratedLifeName(name: String, model: String?): String =
        model?.takeIf { RatedLifeTable.lookup(it) != null } ?: name

    /** The model line to show under a title, or null when it is blank or repeats the title. */
    fun modelLine(name: String, model: String?): String? =
        model?.trim()?.takeIf { it.isNotEmpty() && !sameText(it, name) }

    /**
     * A watch's friendly model from `Build.MODEL`: Google's watches report "Pixel Watch 2", shown as "Google Pixel Watch 2".
     * Any other model is returned unchanged.
     */
    fun friendlyWatchModel(buildModel: String): String {
        val m = buildModel.trim()
        return if (m.startsWith("Pixel Watch", ignoreCase = true)) "Google $m" else m
    }
    /** The title, model line and alias flag a row is stored with ([mergeNames]). */
    data class Resolved(val name: String, val model: String?, val fromBluetooth: Boolean?)

    /**
     * The name to store when [incoming] arrives on top of the stored [existing] state (null = nothing stored yet).
     *
     * There is no user rename feature, so the owner's Bluetooth alias is the highest authority:
     * - A blank incoming name, or one that is just the device address (the tracker's fallback when it may not read names), never
     *   replaces a good stored name.
     * - A source that does not read the phone's Bluetooth alias (watch report, collector, Mac: [BatteryState.aliasFromBluetooth] not
     *   true) never replaces a title that came from it; its name is only a candidate for the model line (a longer text that contains
     *   the model, "Google Pixel Watch 2" over "Pixel Watch 2", wins).
     * - Otherwise the incoming title wins, so a later rename in Android settings (or an alias reset) follows. A stored state without
     *   a model gives its previous name as the model line when the title changed ("Pixel Buds Pro 2" under "SMR's Pixel Buds Pro 2").
     * - An alias equal to the stored name changes nothing.
     */
    fun mergeNames(existing: BatteryState?, incoming: BatteryState): Resolved {
        val inName = incoming.name.trim()
        if (existing == null) return Resolved(incoming.name, modelLine(incoming.name, incoming.model), incoming.aliasFromBluetooth)
        val storedGood = existing.name.isNotBlank()
        if ((inName.isEmpty() || inName == incoming.deviceId || looksLikeAddress(inName)) && storedGood) {
            return Resolved(existing.name, existing.model, existing.aliasFromBluetooth)
        }
        if (existing.aliasFromBluetooth == true && incoming.aliasFromBluetooth != true && storedGood) {
            return Resolved(existing.name, pickModel(existing.name, existing.model, incoming.model ?: incoming.name), true)
        }
        // The stored plain name is only a model when it did not itself come from an alias.
        val previous = existing.name.takeIf { existing.model == null && existing.aliasFromBluetooth != true }
        return Resolved(incoming.name, pickModel(incoming.name, incoming.model, existing.model ?: previous), incoming.aliasFromBluetooth ?: existing.aliasFromBluetooth)
    }

    private val ADDRESS = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    /** Whether [text] is a Bluetooth address, which is what the trackers fall back to when they may not read a name. */
    fun looksLikeAddress(text: String): Boolean = ADDRESS.matches(text.trim())

    /** [primary] unless [secondary] is a longer text that contains it; both dropped when blank or a repeat of [title]. */
    internal fun pickModel(title: String, primary: String?, secondary: String?): String? {
        val a = modelLine(title, primary)
        val b = modelLine(title, secondary)
        if (a == null) return b
        if (b == null) return a
        val ka = key(a); val kb = key(b)
        return if (kb.length > ka.length && kb.contains(ka)) b else a
    }

    /** [state] stored under the names [mergeNames] settled on. */
    fun applyNames(existing: BatteryState?, state: BatteryState): BatteryState {
        val r = mergeNames(existing, state)
        return if (r.name == state.name && r.model == state.model && r.fromBluetooth == state.aliasFromBluetooth) state
        else state.copy(name = r.name, model = r.model, aliasFromBluetooth = r.fromBluetooth)
    }
}
