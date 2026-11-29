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
}
