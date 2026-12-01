package com.rehansyed.batterysync.shared

/**
 * What the maker publishes for one model: rated hours per charge, design battery capacity in mAh, and for earbuds the case figures
 * ([earbuds], the same [RatedLifeSpec] [RatedLifeTable] always held). Any figure the maker does not publish is null; a model is left
 * out of the table rather than guessed.
 */
data class DeviceSpec(
    val model: String,
    /** Hours of use per charge (earbuds: per earbud with noise cancelling on, the figure health is measured against). */
    val ratedHours: Double? = null,
    val designCapacityMah: Double? = null,
    val earbuds: RatedLifeSpec? = null,
)

/** What the lookup knows about a device: every identifier a source gave. All optional; the strongest one that matches wins ([DeviceSpecTable.lookup]). */
data class SpecQuery(
    /** The title shown (may be the owner's own name, "SMR's Buds"). */
    val name: String? = null,
    /** The product or model line: the paired device's original Bluetooth name, a Home Assistant registry model, `Build.MODEL`, the watch's model. */
    val model: String? = null,
    /** The Fast Pair model id of earbuds, upper-case hex without separators, when a source supplies it. */
    val fastPairModelId: String? = null,
    /** The vendor and product ID a Mac reported for a device it reads. */
    val vendorId: Int? = null,
    val productId: Int? = null,
) {
    companion object {
        /** The query for [state]: its names, and the vendor and product ID a Mac relayed. */
        fun of(state: BatteryState): SpecQuery = SpecQuery(name = state.name, model = state.model, vendorId = state.vendorId, productId = state.productId)
    }
}

/** How a [SpecMatch] was found, strongest first: a Fast Pair model id, a vendor and product ID, an exact model text, a name that contains a known alias. */
enum class SpecVia { FAST_PAIR_ID, USB_ID, MODEL, NAME }

data class SpecMatch(val spec: DeviceSpec, val via: SpecVia)

/** Where a figure on a device's page came from. */
enum class FigureSource { USER, SPEC, NONE }

/** A figure and where it came from: [source] is what the page says ("From the maker's spec", "Your value"). */
data class Figure(val value: Double?, val source: FigureSource, val model: String? = null) {
    /** The line under the figure on the device page, null when there is none. */
    val sourceText: String? get() = when (source) {
        FigureSource.USER -> "Your value"
        FigureSource.SPEC -> "From the maker's spec" + (model?.let { " ($it)" } ?: "")
        FigureSource.NONE -> null
    }
}

/**
 * The rated hours and design capacity health is measured against, per device: the user's typed value wins, else the model's spec.
 * [hours] and [mah] say where each came from.
 */
data class EffectiveSpec(val hours: Figure, val mah: Figure, val match: SpecMatch?)

/**
 * Built-in specs for every device type, found by model and not only by the name the user sees: earbuds by Fast Pair model id or the
 * paired device's original name, Mac-read devices by vendor and product ID, Home Assistant devices by the registry's model, the phone by
 * `Build.MODEL`, the watch by its model. [DEFAULT] is the app's table; tests build their own.
 *
 * Every figure in [DEFAULT] was checked against the maker's own page; each entry carries its source URL in a comment.
 */
class DeviceSpecTable(private val entries: List<Entry>) {
    /** A model's spec and every key that finds it. Text keys are normalised ([normalize]); ids are as the sources give them. */
    class Entry(
        val spec: DeviceSpec,
        /** Name fragments: matched when the normalised name or model line contains one (the longest alias wins). */
        val aliases: List<String> = emptyList(),
        /** Whole model texts (`Build.MODEL`, a Home Assistant model, a watch model), matched when the normalised model equals one. */
        val models: List<String> = emptyList(),
        val fastPairIds: Set<String> = emptySet(),
        val usbIds: Set<Pair<Int, Int>> = emptySet(),
    )

    /** The spec for [q], by the strongest key: Fast Pair id, vendor and product ID, exact model, then a known alias in the model line or the name. Null when nothing matches. */
    fun lookup(q: SpecQuery): SpecMatch? {
        q.fastPairModelId?.uppercase()?.takeIf { it.isNotEmpty() }?.let { id ->
            entries.firstOrNull { id in it.fastPairIds }?.let { return SpecMatch(it.spec, SpecVia.FAST_PAIR_ID) }
        }
        if (q.vendorId != null && q.productId != null) {
            val key = q.vendorId to q.productId
            entries.firstOrNull { key in it.usbIds }?.let { return SpecMatch(it.spec, SpecVia.USB_ID) }
        }
        val model = q.model?.let(::normalize)?.takeIf { it.isNotEmpty() }
        if (model != null) entries.firstOrNull { e -> model in e.models.map(::normalize) }?.let { return SpecMatch(it.spec, SpecVia.MODEL) }
        // The model line (a paired device's original name) is looked at before the title: the title may be anything the owner typed.
        for (text in listOfNotNull(model, q.name?.let(::normalize)?.takeIf { it.isNotEmpty() })) {
            var best: Entry? = null
            var bestLen = 0
            for (e in entries) for (a in e.aliases) {
                val alias = normalize(a)
                // The longest alias wins, so "Pixel Buds Pro 2" is never read as "Pixel Buds Pro".
                if (alias.length > bestLen && text.contains(alias)) { best = e; bestLen = alias.length }
            }
            if (best != null) return SpecMatch(best.spec, SpecVia.NAME)
        }
        return null
    }

    /** The figures for [q]: [userHours] and [userMah] (null or not positive = none) win, the spec fills in the rest. */
    fun resolve(q: SpecQuery, userHours: Double? = null, userMah: Double? = null): EffectiveSpec {
        val match = lookup(q)
        fun figure(user: Double?, spec: Double?): Figure = when {
            user != null && user > 0 -> Figure(user, FigureSource.USER, match?.spec?.model)
            spec != null && spec > 0 -> Figure(spec, FigureSource.SPEC, match?.spec?.model)
            else -> Figure(null, FigureSource.NONE)
        }
        return EffectiveSpec(figure(userHours, match?.spec?.ratedHours), figure(userMah, match?.spec?.designCapacityMah), match)
    }

    companion object {
        /** Lower-case letters and digits only, so "SMR's Pixel Buds Pro 2", "pixel-buds pro 2" and "PixelBudsPro2" agree. */
        fun normalize(text: String): String = RatedLifeTable.normalize(text)

        /**
         * The app's table. The earbuds are [RatedLifeTable]'s entries (their case figures included); the other device types follow, each
         * with the maker's page it was read from.
         */
        val DEFAULT: DeviceSpecTable = DeviceSpecTable(
            RatedLifeTable.earbudsSpecs.map { (s, aliases) -> Entry(DeviceSpec(s.model, ratedHours = s.earbudHours, earbuds = s), aliases = aliases) },
        )
    }
}
