package com.rehansyed.batterysync.shared

/**
 * The maker's rated battery life for one earbuds model, in hours.
 *
 * Makers publish two figures per noise cancelling mode: the earbuds alone, and the "total" with the case (the earbuds'
 * own charge plus every recharge the case can give). Health uses the ANC-on figures ([earbudHours], [caseTotalHours]):
 * most people listen with noise cancelling on, and the lower figure keeps health from reading too low. Models with a
 * single published figure (no ANC, or a single rated mode) have no ANC-off values.
 */
data class RatedLifeSpec(
    val model: String,
    /** Hours per earbud on one charge, noise cancelling on (the figure health is measured against). */
    val earbudHours: Double,
    /** Hours on the case's total with the earbuds, noise cancelling on. */
    val caseTotalHours: Double,
    val earbudHoursAncOff: Double? = null,
    val caseTotalHoursAncOff: Double? = null,
) {
    /**
     * Hours of listening the case alone adds on top of one full earbud charge: total minus ONE earbud charge. The
     * "total" counts the earbuds' own first charge once (one audio stream, both buds play at the same time), so
     * subtracting two earbud charges would undercount the case. Null if the figures leave nothing for the case.
     */
    val caseOnlyHours: Double? get() = (caseTotalHours - earbudHours).takeIf { it > 0 }
}

/** Where the rated life used for health came from. */
enum class RatedSource { USER, SPEC, NONE }

/**
 * The rated life health is measured against.
 *
 * @property earbudHours per earbud: the user's value if they typed one, else the model's spec.
 * @property caseOnlyHours the case's own figure; only the spec has it.
 * @property specEarbudHours the spec's earbud figure (what the Rated life sheet offers as the default), or null.
 */
data class EffectiveRated(
    val earbudHours: Double?,
    val caseOnlyHours: Double?,
    val specEarbudHours: Double?,
    val source: RatedSource,
    val model: String?,
)

/** Built-in rated battery life for common earbuds, so health works without the user typing a figure. */
object RatedLifeTable {
    /** Lower-case letters and digits only, so "SMR's Pixel Buds Pro 2", "pixel-buds pro 2" and "PixelBudsPro2" agree. */
    internal fun normalize(name: String): String = buildString { for (c in name) if (c.isLetterOrDigit()) append(c.lowercaseChar()) }

    private class Entry(val spec: RatedLifeSpec, vararg val aliases: String)

    /** The earbuds entries as (spec, normalised aliases), for [DeviceSpecTable]: one table of every device type reads them. */
    internal val earbudsSpecs: List<Pair<RatedLifeSpec, List<String>>> get() = entries.map { it.spec to it.aliases.toList() }

    // Every figure below was checked against the maker's own page on 2026-11-29. A model is left out rather than guessed.
    private val entries = listOf(
        // Google Pixel Buds Pro 2: 8 h earbuds / 30 h with case, ANC on; 12 h / 48 h, ANC off.
        // https://store.google.com/us/product/pixel_buds_pro_2_specs and https://support.google.com/googlepixelbuds/answer/7544332
        Entry(RatedLifeSpec("Pixel Buds Pro 2", 8.0, 30.0, 12.0, 48.0), "pixelbudspro2"),
        // Google Pixel Buds Pro: 7 h / 20 h with ANC on; 11 h / 31 h with ANC off.
        // https://support.google.com/googlepixelbuds/answer/7544332
        Entry(RatedLifeSpec("Pixel Buds Pro", 7.0, 20.0, 11.0, 31.0), "pixelbudspro"),
        // Google Pixel Buds A-Series: up to 5 h listening / 24 h with case (no ANC, one figure).
        // https://support.google.com/googlepixelbuds/answer/7544332
        Entry(RatedLifeSpec("Pixel Buds A-Series", 5.0, 24.0), "pixelbudsaseries", "pixelbudsa"),
        // Samsung Galaxy Buds2: 5 h / 20 h with ANC on; 7.5 h / 29 h with ANC off (Samsung's spec sheet).
        // https://www.samsungmobilepress.com/media-assets/galaxy_buds2/?tab=specs
        Entry(RatedLifeSpec("Galaxy Buds2", 5.0, 20.0, 7.5, 29.0), "galaxybuds2"),
        // Samsung Galaxy Buds2 Pro: 5 h / 18 h with ANC on; 8 h / 29 h with ANC off (Samsung US newsroom product listing).
        // https://news.samsung.com/us/tag/galaxy-buds2-pro/feed/
        Entry(RatedLifeSpec("Galaxy Buds2 Pro", 5.0, 18.0, 8.0, 29.0), "galaxybuds2pro"),
        // Samsung Galaxy Buds3 Pro: 6 h / 26 h with ANC on; 7 h / 30 h with ANC off (Samsung US product page, battery life
        // row; NOT 8 h off: the 6.0/30 h "play time" row is a separate figure). https://www.samsung.com/us/mobile-audio/galaxy-buds3-pro
        Entry(RatedLifeSpec("Galaxy Buds3 Pro", 6.0, 26.0, 7.0, 30.0), "galaxybuds3pro"),
        // Apple AirPods Pro (2nd generation): up to 6 h listening, 30 h with the case; Apple's test ran with ANC on, and
        // gives no separate ANC-off figure. https://support.apple.com/111851
        // A plain "AirPods Pro" name is NOT matched: the name does not say which generation (the first one rates 4.5 h).
        Entry(RatedLifeSpec("AirPods Pro 2", 6.0, 30.0), "airpodspro2"),
    )

    /** The spec for the Bluetooth [name] of an earbuds model (case, spacing and an owner prefix do not matter), or null. */
    fun lookup(name: String?): RatedLifeSpec? {
        val key = name?.let(::normalize)?.takeIf { it.isNotEmpty() } ?: return null
        var best: RatedLifeSpec? = null
        var bestLen = 0
        for (e in entries) for (a in e.aliases) {
            // The longest alias wins, so "Pixel Buds Pro 2" is never read as "Pixel Buds Pro".
            if (a.length > bestLen && key.contains(a)) { best = e.spec; bestLen = a.length }
        }
        return best
    }

    /**
     * What health is measured against for a device called [deviceName] whose user-entered rated life is [userHours]
     * (null or not positive = none). A typed value wins for the earbuds; the spec fills in whatever the user did not give.
     */
    fun resolve(deviceName: String?, userHours: Double?): EffectiveRated {
        val spec = lookup(deviceName)
        val user = userHours?.takeIf { it > 0 }
        return when {
            user != null -> EffectiveRated(user, spec?.caseOnlyHours, spec?.earbudHours, RatedSource.USER, spec?.model)
            spec != null -> EffectiveRated(spec.earbudHours, spec.caseOnlyHours, spec.earbudHours, RatedSource.SPEC, spec.model)
            else -> EffectiveRated(null, null, null, RatedSource.NONE, null)
        }
    }

    /** "From the model's spec: 8 h" style hours: "8", "7.5". */
    fun hoursText(hours: Double): String = if (hours == kotlin.math.floor(hours)) hours.toLong().toString() else hours.toString()
}
