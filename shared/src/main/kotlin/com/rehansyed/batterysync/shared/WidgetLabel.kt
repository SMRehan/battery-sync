package com.rehansyed.batterysync.shared

/**
 * The label a widget draws for a device: the device's name without the owner's name in front, so a widget on a home screen (or a
 * screenshot of one) does not carry it. "Alex's Buds" is "Buds", "Alex Kim's Pixel 8" is "Pixel 8". The app's own lists keep the full name.
 */
object WidgetLabel {
    /** A leading owner: one or two words, then a possessive ('s, or the plural-owner apostrophe), then the rest. Both apostrophe marks. */
    private val OWNER = Regex("^\\S+(?:\\s\\S+)?(?:['’]s|s['’])\\s+(\\S.*)$", RegexOption.IGNORE_CASE)

    /** [name] without a leading possessive owner; the name itself when there is none or nothing would be left. */
    fun of(name: String): String {
        val trimmed = name.trim()
        return OWNER.matchEntire(trimmed)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: trimmed
    }
}
