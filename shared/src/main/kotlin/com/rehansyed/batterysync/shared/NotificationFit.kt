package com.rehansyed.batterysync.shared

import kotlin.math.ceil

/**
 * The notification's text-fitting decisions (HANDOVER §6) as pure functions: the phone side only
 * supplies [measure], the width in pixels of a string at the real text size (a `Paint.measureText`),
 * so what stays, shrinks or drops can be unit tested.
 */
object NotificationFit {
    /** No-break space: keeps a device's name, level and age on one line. */
    const val NBSP = ' '

    /** Between devices: a no-break space then "· ", so the dot ends a line and never starts one. */
    const val SEPARATOR = " · "

    /** Gap between the start and the end mark, in the same unit as the widths. */
    const val MARKS_GAP_DP = 8

    /** One device as an unbreakable unit: "Pixel Buds Pro 2 58%". */
    fun deviceItem(name: String, level: Int, age: String? = null): String =
        (listOf(name, "$level%") + listOfNotNull(age)).joinToString(" ").replace(' ', NBSP)

    /**
     * Number of lines [text] takes at [maxWidth] when broken at plain spaces only (no-break spaces
     * stay glued, as in a TextView). A word wider than a line breaks by characters.
     */
    fun lineCount(text: String, measure: (String) -> Float, maxWidth: Float): Int {
        var lines = 1
        var cur = ""
        for (word in text.split(' ')) {
            if (word.isEmpty()) continue
            val candidate = if (cur.isEmpty()) word else "$cur $word"
            if (measure(candidate) <= maxWidth) { cur = candidate; continue }
            if (cur.isNotEmpty()) lines++
            val w = measure(word)
            if (w > maxWidth) {
                lines += ceil(w / maxWidth).toInt() - 1
                cur = ""
            } else {
                cur = word
            }
        }
        return lines
    }

    /**
     * The head text: whole [devices] joined by [SEPARATOR], as many as fit in [maxLines] lines of
     * [maxWidth], then "+N" for the rest ("… · Pixel Buds Pro 2 58% · +2"). Only a first device
     * that is too long on its own is left to the TextView to ellipsize.
     */
    fun headText(devices: List<String>, measure: (String) -> Float, maxWidth: Float, maxLines: Int): String {
        if (devices.isEmpty()) return ""
        fun text(k: Int) = devices.take(k).joinToString(SEPARATOR) +
            if (k < devices.size) SEPARATOR + "+${devices.size - k}" else ""
        for (k in devices.size downTo 1) {
            val t = text(k)
            if (lineCount(t, measure, maxWidth) <= maxLines) return t
        }
        return text(1)
    }

    /** The four ways the marks row can read, widest first (HANDOVER §6 steps a to d). */
    data class MarkSteps(val fullStart: String, val shortStart: String, val fullEnd: String, val shortEnd: String)

    /**
     * Picks the start and end mark that fit one row of [maxWidth] with [gap] between them. The end
     * mark wins and is never shortened below [MarkSteps.shortEnd]: (a) full start and end; (b) short
     * start and full end; (c) short start and short end; (d) the end alone. [fromShort] starts at (c)
     * (larger text). A start that is empty leaves the end alone.
     */
    fun marks(steps: MarkSteps, measure: (String) -> Float, maxWidth: Float, gap: Float, fromShort: Boolean = false): Pair<String, String> {
        fun fits(start: String, end: String): Boolean =
            measure(end) + (if (start.isEmpty()) 0f else gap + measure(start)) <= maxWidth
        val candidates = buildList {
            if (!fromShort) {
                add(steps.fullStart to steps.fullEnd)
                add(steps.shortStart to steps.fullEnd)
            }
            add(steps.shortStart to steps.shortEnd)
            add("" to steps.fullEnd)
        }
        return candidates.firstOrNull { (s, e) -> fits(s, e) } ?: ("" to steps.shortEnd)
    }
}
