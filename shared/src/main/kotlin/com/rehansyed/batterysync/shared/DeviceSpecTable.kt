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
    /** True when the battery is a cell the user swaps (AA, AAA): there is no rechargeable capacity, and the page says "replaceable battery". */
    val replaceable: Boolean = false,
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
data class Figure(val value: Double?, val source: FigureSource, val model: String? = null, val replaceable: Boolean = false) {
    /** The line under the figure on the device page, null when there is none. */
    val sourceText: String? get() = when (source) {
        FigureSource.USER -> "Your value"
        FigureSource.SPEC -> "From the maker's spec" + listOfNotNull(model, "replaceable battery".takeIf { replaceable }).takeIf { it.isNotEmpty() }?.joinToString(", ", " (", ")").orEmpty()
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
        /** Literal lower-case texts found anywhere in the name or model line, for names a normalised alias would over-match ("galaxy buds+"). */
        val literals: List<String> = emptyList(),
        /** Whole-word rules on the name or model line: every word of a rule present and none of its excluded words ("k380" does not find "K380s"). */
        val rules: List<NameRule> = emptyList(),
    )

    /** Matches a name or model line that has every one of [words] as a whole word (lower case, split on anything that is not a letter or digit) and none of [without]. */
    class NameRule(val words: Set<String>, val without: Set<String> = emptySet())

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
        for (raw in listOfNotNull(q.model, q.name)) {
            val low = raw.lowercase()
            val words = low.split(WORD_SPLIT).filter { it.isNotEmpty() }.toSet()
            entries.firstOrNull { e -> e.literals.any { it in low } || e.rules.any { r -> words.containsAll(r.words) && words.none { it in r.without } } }
                ?.let { return SpecMatch(it.spec, SpecVia.NAME) }
        }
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
            spec != null && spec > 0 -> Figure(spec, FigureSource.SPEC, match?.spec?.model, match?.spec?.replaceable == true)
            else -> Figure(null, FigureSource.NONE)
        }
        return EffectiveSpec(figure(userHours, match?.spec?.ratedHours), figure(userMah, match?.spec?.designCapacityMah), match)
    }

    companion object {
        private val WORD_SPLIT = Regex("[^a-z0-9]+")

        /** Lower-case letters and digits only, so "SMR's Pixel Buds Pro 2", "pixel-buds pro 2" and "PixelBudsPro2" agree. */
        fun normalize(text: String): String = RatedLifeTable.normalize(text)

        // Figures: the maker's own pages, read 2026-12-01. A figure the maker does not publish is left out, never guessed. Months at 730 h.
        private val phoneAndWatch = listOf(
            // Google Pixel 8 (Build.MODEL "Pixel 8"): 4,485 mAh rated minimum (4,575 mAh typical); 24 h from Google's median-user test. The phone's own
            // design capacity (Android's power profile, or the user's value) is used first: this is only the fallback.
            // https://store.google.com/in/product/pixel_8_specs and https://store.google.ca/product/pixel_8_specs
            Entry(DeviceSpec("Pixel 8", ratedHours = 24.0, designCapacityMah = 4485.0), models = listOf("Pixel 8")),
            // Google Pixel Watch 2: 306 mAh; 24 h with the always-on display on (no figure with it off is published).
            // https://support.google.com/googlepixelwatch/answer/12652072
            Entry(DeviceSpec("Pixel Watch 2", ratedHours = 24.0, designCapacityMah = 306.0), models = listOf("Google Pixel Watch 2", "Pixel Watch 2")),
        )

        private val accessories = listOf(
            // Logitech MX Master 3 (the original, vendor 0x046D, product 0xB023 as the Mac sends it): 500 mAh, up to 70 days = 1,680 h per charge.
            // Found by ID only: a name match would also catch the MX Master 3S.
            // https://support.logi.com/hc/en-ch/articles/360035271293
            Entry(DeviceSpec("MX Master 3", ratedHours = 1680.0, designCapacityMah = 500.0), usbIds = setOf(0x046D to 0xB023)),
            // Logitech M720 Triathlon: 1 x AA (not rechargeable), up to 24 months = 17,520 h.
            // https://www.logitech.com/en-za/shop/p/m720-triathlon
            Entry(DeviceSpec("M720 Triathlon", ratedHours = 17_520.0, replaceable = true), rules = listOf(Rule("m720"))),
            // Logitech K380: 2 x AAA, up to 24 months = 17,520 h. The K380s (Pebble Keys 2, 36 months) is another model: "k380s" is not the word "k380".
            // https://www.logitech.com/content/dam/logitech/en/business/pdf/k380-multi-device-blurtooth-keyboard.pdf
            Entry(DeviceSpec("K380", ratedHours = 17_520.0, replaceable = true), rules = listOf(Rule("k380"))),
            // Keychron K6 (wireless, backlit; vendor 0x05AC, product 0x024F as the Mac sends it): 4,000 mAh; 72 h with the backlight on (static RGB), 240 h
            // with it off. 72 h is the rated figure: the backlight is on by default. The K6 Pro is a different model.
            // https://www.keychron.com/products/keychron-k6-wireless-mechanical-keyboard
            Entry(DeviceSpec("Keychron K6", ratedHours = 72.0, designCapacityMah = 4000.0), usbIds = setOf(0x05AC to 0x024F), rules = listOf(Rule("keychron", "k6", without = setOf("pro")))),
            // Reolink Video Doorbell (Battery), the original: 7,000 mAh, up to 5 months = 3,650 h. Found by the Home Assistant device's model text only,
            // and only when it names this model (Home Assistant shows it as "Reolink Video Doorbell Battery"): a model that does not say which doorbell it is gets no figure.
            // https://reolink.com/product/reolink-doorbell-battery/
            Entry(DeviceSpec("Reolink Video Doorbell (Battery)", ratedHours = 3650.0, designCapacityMah = 7000.0), models = listOf("Reolink Video Doorbell Battery", "Reolink Video Doorbell (Battery)", "Reolink Doorbell Battery")),
            // Reolink Battery Video Doorbell (2nd Gen): up to 300 days = 7,200 h at 5 min of recording a day; the capacity is not published.
            // https://reolink.com/product/reolink-video-doorbell-2nd-gen/
            Entry(DeviceSpec("Reolink Battery Video Doorbell (2nd Gen)", ratedHours = 7200.0), models = listOf("Reolink Battery Video Doorbell (2nd Gen)", "Reolink Video Doorbell 2nd Gen")),
        )

        private val macs = listOf(
            // MacBook Pro 14-inch 2021 (MacBookPro18,3): 70 Wh, 11 h web, 17 h video. The Mac sends its own design capacity: only the rated hours (web) are new.
            // https://support.apple.com/en-us/111902
            Entry(DeviceSpec("MacBook Pro 14-inch (2021)", ratedHours = 11.0), models = listOf("MacBookPro18,3")),
            // MacBook Pro 14-inch 2023, M2 Max (Mac14,5): 70 Wh, 12 h web, 18 h video.
            // https://support.apple.com/en-us/111340
            Entry(DeviceSpec("MacBook Pro 14-inch (2023, M2 Max)", ratedHours = 12.0), models = listOf("Mac14,5")),
        )

        private fun Rule(vararg words: String, without: Set<String> = emptySet()) = NameRule(words.toSet(), without)

        /**
         * The app's table. The earbuds are [RatedLifeTable]'s entries (their case figures included); the phone, watch, accessories and Macs follow,
         * each with the maker's page it was read from.
         */
        val DEFAULT: DeviceSpecTable = DeviceSpecTable(
            RatedLifeTable.earbudsSpecs.map { e ->
                Entry(DeviceSpec(e.spec.model, ratedHours = e.spec.earbudHours, designCapacityMah = e.designMah, earbuds = e.spec), aliases = e.aliases, literals = e.literals)
            } + phoneAndWatch + accessories + macs,
        )
    }
}
