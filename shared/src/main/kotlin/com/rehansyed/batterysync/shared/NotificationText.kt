package com.rehansyed.batterysync.shared

import java.util.Locale

/** One stored reading of the phone, reduced to what the notification's strip, marks and stats need. */
data class HistorySample(
    val timestampMs: Long,
    val level: Int,
    val charging: Boolean,
    /** Null when the reading did not record the screen. */
    val screenOn: Boolean? = null,
)

/** The block at the end of the head row: a big number and a small label, filled to the phone's level. */
data class HeadBlock(
    val num: String,
    val label: String,
    /** Low colour family (at or under the low threshold, not charging). */
    val low: Boolean,
    /** Spoken form, e.g. "4 hours 16 minutes to 30%". */
    val description: String,
)

/** What the stored history says about the current plug state and the screen. */
data class HistorySummary(
    /** When the current charging or discharging run began, or null with no history. */
    val runStartMs: Long?,
    /** False when the run reaches the oldest sample, so the real start may be earlier. */
    val runComplete: Boolean,
    val firstSampleMs: Long?,
    /** Screen-on time within the current run, null when the readings carry no screen data. */
    val screenOnMs: Long?,
)

/**
 * What the notification keeps at a font scale (HANDOVER §6 "Large text"): the expanded view must
 * stay inside about [NotifBudget.LIMIT_DP] dp, so content drops in steps as text grows: first the
 * second line of a device cell and the screen time, then the strip, the marks and all but one column.
 */
data class NotifLayout(
    /** Title without the phone name ("82% · discharging"). */
    val shortTitle: Boolean,
    /** Lines of the head text of the collapsed and the standard forms (the expanded head text, the phone's stats, is always one line). */
    val textLines: Int,
    /** Strip and marks under the head row. */
    val strip: Boolean,
    /** Facts on the phone's stats line (the expanded head text). */
    val stats: StatsFacts,
    /** Collapsed view shows only the title and the block number (the label moves to the description). */
    val collapsedCompact: Boolean,
    /** Second line (the one-line stat) in a device cell; without it a cell is one line, 30dp. */
    val cellStat: Boolean,
    /** Most cells, counting the "+N more" cell. */
    val maxSlots: Int,
    /** Cells may sit in two columns (from four cells up); false keeps one column. */
    val twoColumns: Boolean,
    /** The marks row starts at its short start and short end. */
    val marksFromShort: Boolean,
    /** The strip is the tall one (45 dp, a plot of about 18 dp): under 1.15 text; from there on it is 40 dp ([NotifBudget.stripDp]). */
    val tallStrip: Boolean = false,
) {
    /** The strip's height in the expanded view, dp. */
    val stripDp: Double get() = if (tallStrip) NotifBudget.STRIP_DP else NotifBudget.STRIP_COMPACT_DP

    /** Widest the head block may be, dp: 96, or 136 at 200% text. */
    val blockMaxDp: Int get() = if (collapsedCompact) 136 else 96

    companion object {
        const val FONT_130 = 1.15f
        const val FONT_200 = 1.7f

        /** From this scale on the cells take one full-width column: the half-width names truncate ("Wireles…"). */
        const val FONT_ONE_COLUMN = 1.3f

        /** The layout for [fontScale]: under 1.15 full (the stat line as long as it fits), 1.15 to 1.7 trimmed, from 1.7 minimal. */
        fun forFontScale(fontScale: Float): NotifLayout = when {
            fontScale >= FONT_200 -> NotifLayout(true, 1, false, StatsFacts.TWO, true, false, 3, false, true)
            // The strip and marks stay while they fit (up to about 1.55); a scale in between that does not fit drops them early.
            // 1.3 to 1.7: one column of 30 dp cells (no stat line); as many rows as the budget holds (at least 3, never 6+ rows).
            fontScale >= FONT_ONE_COLUMN -> {
                val strip = NotifBudget.fits(fontScale, stat = false)
                NotifLayout(false, 1, strip, StatsFacts.THREE, false, false, NotifBudget.maxRows(fontScale, stat = false, strip = strip), false, true)
            }
            fontScale >= FONT_130 -> NotifLayout(false, 1, NotifBudget.fits(fontScale, stat = false), StatsFacts.THREE, false, false, NotificationCells.MAX_SLOTS, true, true)
            // Under 1.15 the stat line stays while three rows of two-line cells fit the budget (up to about 1.02); a scale
            // in between that does not fit drops it early, so the view never leaves 248dp.
            else -> NotifLayout(false, 2, true, StatsFacts.FOUR, false, NotifBudget.fits(fontScale, stat = true), NotificationCells.MAX_SLOTS, true, false, tallStrip = true)
        }
    }
}

/** How many facts the stats line shows: four (all), three (no screen or wear), two (temperature and health). */
enum class StatsFacts { FOUR, THREE, TWO }

/**
 * How sure the notification may sound about one prediction (HANDOVER §6, notification-only exception to
 * "never a prediction without its track record"): the time stays, but carries "~" and the remaining
 * learning time until the predictor has a track record for that target.
 */
data class Certainty(
    /** Prefix the predicted time with "~" (no track record yet). */
    val tilde: Boolean,
    /** Appended to the marks: "learning: 3 more days" or "±14 m"; empty when unknown. */
    val marksSuffix: String,
    /** Appended to the spoken block: ", still learning, 3 more days" or ", usually within 14 minutes". */
    val descriptionSuffix: String,
) {
    /** "~" while learning, else nothing. */
    val prefix: String get() = if (tilde) "~" else ""

    companion object {
        /** No claim either way (no prediction, or a caller that does not know): no "~", no suffix. */
        val NONE = Certainty(false, "", "")

        /**
         * The decision. [hasRecord] is the same test the PredictionRow uses (scored outcomes cover
         * [PredictionScoring.MIN_DAYS] days); [daysNeeded] is how many more days until it does;
         * [meanAbsErrorMin] is the prediction's mean absolute error in minutes (null if unknown).
         */
        fun of(hasRecord: Boolean, daysNeeded: Int, meanAbsErrorMin: Int?): Certainty {
            if (!hasRecord) {
                val n = daysNeeded.coerceAtLeast(1)
                val days = "$n more ${if (n == 1) "day" else "days"}"
                return Certainty(true, "learning: $days", ", still learning, $days")
            }
            val m = meanAbsErrorMin?.coerceAtLeast(0) ?: return NONE
            return Certainty(false, "\u00B1$m m", ", usually within $m ${if (m == 1) "minute" else "minutes"}")
        }

        /** The decision from a track record (null = nothing resolved yet), with the app's own record test. */
        fun of(record: TrackRecord?): Certainty {
            val has = record != null && record.days >= PredictionScoring.MIN_DAYS
            return of(has, PredictionScoring.MIN_DAYS - (record?.days ?: 0), record?.meanAbsErrorMin)
        }
    }
}

/**
 * Every string and number the ongoing notification shows (HANDOVER §6), as pure functions so
 * they can be unit tested. The phone side only draws them.
 */
object NotificationText {
    /** The strip covers this much history. */
    const val STRIP_WINDOW_MS = 6 * 3_600_000L

    /** Phone temperature from which the title says "hot". */
    const val HOT_C = 40f

    /** A gap between readings longer than this does not count as screen-on time. */
    private const val MAX_SCREEN_GAP_MS = 5 * 60_000L

    /**
     * "4h 16m" (compact, for the block, at most 6 characters) or "4 h 16 m" (spaced); under an hour
     * "9 m". Compact: under 10 h "4h 16m", 10 to 48 h whole hours "23h", from 48 h "3 days". The
     * exact time stays in the marks.
     */
    fun duration(minutes: Int, compact: Boolean = false): String {
        val m = minutes.coerceAtLeast(0)
        return when {
            m < 60 -> "$m m"
            compact && m >= 48 * 60 -> "${m / 1440} days"
            compact && m >= 10 * 60 -> "${m / 60}h"
            compact -> "${m / 60}h ${m % 60}m"
            m >= 48 * 60 -> "${m / 1440} d ${m / 60 % 24} h"
            else -> "${m / 60} h ${m % 60} m"
        }
    }

    /** "4 hours 16 minutes", for content descriptions. */
    fun durationWords(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        fun unit(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"
        return when {
            m < 60 -> unit(m, "minute")
            m % 60 == 0 -> unit(m / 60, "hour")
            else -> unit(m / 60, "hour") + " " + unit(m % 60, "minute")
        }
    }

    /**
     * Spaced duration with "min" for the phone's stats line and the device cells: "45 min", "1 h 45 min", "2 h"
     * (no zero minutes), "2 d 3 h" from 48 h. The compact form of [duration] stays for the block.
     */
    fun minutesText(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        return when {
            m < 60 -> "$m min"
            m >= 48 * 60 -> "${m / 1440} d ${m / 60 % 24} h"
            m % 60 == 0 -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }

    /** State words after the level, only when the state is not ordinary discharging: "charging", "plugged in", "low", "hot". */
    private fun stateWords(level: Int, charging: Boolean, low: Boolean, tempC: Float?, plugged: Boolean = false): String =
        listOfNotNull(
            ChargeDisplay.lowerText(ChargeDisplay.of(level, charging, plugged = plugged)),
            "low".takeIf { low && !charging && !plugged },
            "hot".takeIf { tempC != null && tempC >= HOT_C },
        ).joinToString("") { " · $it" }

    /** Title without the phone name for very large text: "82%", "64% · charging", "100% · full · on charger", "3% · hot". */
    fun shortTitle(name: String, level: Int?, charging: Boolean, tempC: Float?, low: Boolean = false, plugged: Boolean = false): String {
        if (level == null) return name
        return "$level%" + stateWords(level, charging, low, tempC, plugged)
    }

    /** "Pixel 8 · 82%"; a state word only when not ordinary discharging: "· charging", "· low", "· hot". Just the name before the first reading. */
    fun title(name: String, level: Int?, charging: Boolean, tempC: Float?, low: Boolean = false, plugged: Boolean = false): String {
        if (level == null) return name
        return "$name · $level%" + stateWords(level, charging, low, tempC, plugged)
    }

    /**
     * Title and body of the charging Live Update (Android 16+). With the alarm armed the title is
     * "Charging to 80% · 16:40" and the body starts with "Full ~17:35"; without it the title carries the
     * full time ("Charging · full ~17:35"). The body starts with the level unless the title already shows
     * it ("Charging · 77%"), so the number is never said twice. The full time is left out while there is no
     * estimate (first minutes), when holding and at 100 % (the caller passes null).
     */
    fun chargingLive(
        level: Int,
        currentMa: Int?,
        devicesText: String?,
        alarmLevel: Int?,
        alarmAt: String?,
        fullAtMs: Long?,
        fullApprox: Boolean,
        nowMs: Long,
        clock: (Long) -> String,
    ): Pair<String, String> {
        val alarmed = alarmLevel != null && alarmAt != null
        val fullLower = fullAtMs?.let { ChargeEta.fullText(it, nowMs, fullApprox, clock, capital = false) }
        val full = ChargeDisplay.of(level, true) == ChargeDisplay.Kind.FULL_ON_CHARGER
        val levelInTitle = !alarmed && fullLower == null && !full
        val title = when {
            full -> ChargeDisplay.FULL_TEXT
            alarmed -> "Charging to $alarmLevel% \u00B7 $alarmAt"
            fullLower != null -> "Charging \u00B7 $fullLower"
            else -> "Charging \u00B7 $level%"
        }
        val body = listOfNotNull(
            fullAtMs?.takeIf { alarmed }?.let { ChargeEta.fullText(it, nowMs, fullApprox, clock) },
            "$level%".takeIf { !levelInTitle },
            currentMa?.let { current(it) },
            devicesText,
        ).joinToString(" \u00B7 ")
        return title to body
    }

    /** Device name without its parenthesised or dashed suffix: "Pixel Buds Pro 2 (Pixel)" becomes "Pixel Buds Pro 2". */
    fun shortName(name: String): String = name.substringBefore(" (").substringBefore(" –").trim().ifEmpty { name }

    /** "3h ago" becomes "3 h ago"; "now ago" becomes "just now". */
    fun ago(line: String): String {
        val m = Regex("^(\\d+)([mhd]) ago$").matchEntire(line) ?: return if (line == "now ago") "just now" else line
        return "${m.groupValues[1]} ${m.groupValues[2]} ago"
    }

    /** The head text's devices as unbreakable units ("Pixel Buds Pro 2 58%"); stale ones carry their age. */
    fun headDevices(rows: List<NotifRow>): List<String> =
        rows.map { r -> NotificationFit.deviceItem(shortName(r.name), r.level, if (r.stale) ago(r.line) else null) }

    /**
     * Head text: the other devices that fit [maxLines] lines of [maxWidth] (see [NotificationFit.headText]),
     * "+N" for the rest. Without a [measure] every device is listed.
     */
    fun headText(rows: List<NotifRow>, measure: ((String) -> Float)? = null, maxWidth: Float = 0f, maxLines: Int = 2): String {
        val devices = headDevices(rows)
        if (devices.isEmpty()) return "No other devices yet"
        return if (measure == null) devices.joinToString(NotificationFit.SEPARATOR)
        else NotificationFit.headText(devices, measure, maxWidth, maxLines)
    }

    /** Devices the notification lists as connected: not the phone, not the ones that left (stale); earbuds parts count once. */
    fun connectedCount(rows: List<NotifRow>): Int = rows.filter { !it.stale }.distinctBy { it.deviceId }.size

    /**
     * The one-line head text of the collapsed (and minimized) form: the number of connected devices,
     * "2 devices" or "1 device", instead of the first device's name. "No other devices yet" with no rows
     * at all, "No devices connected" when every listed device has left.
     */
    fun connectedText(rows: List<NotifRow>): String {
        if (rows.isEmpty()) return "No other devices yet"
        return when (val n = connectedCount(rows)) {
            0 -> "No devices connected"
            1 -> "1 device"
            else -> "$n devices"
        }
    }

    /**
     * The other connected devices as a count only, "+3 devices" or "+1 device", for the lock screen and the
     * always-on display, which must never show a device name. Null when none is connected.
     */
    fun deviceCountText(rows: List<NotifRow>): String? = when (val n = connectedCount(rows)) {
        0 -> null
        1 -> "+1 device"
        else -> "+$n devices"
    }

    /** The target of a prediction text such as "30% at 23:40", or null. */
    fun targetOf(prediction: String?): Int? =
        prediction?.let { Regex("^(\\d{1,3})%").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * The head block. Charging: the time the alarm level is reached ("19:52" / "80% at"), else the
     * time it is full, else the level. Discharging: time to the predicted target ("4h 16m" /
     * "to 30%"); at a low level whose target is near zero the label reads "to off".
     */
    fun block(
        level: Int,
        charging: Boolean,
        low: Boolean,
        minutesToTarget: Int?,
        targetLevel: Int?,
        alarmLevel: Int?,
        fullEtaMs: Long?,
        nowMs: Long,
        clock: (Long) -> String,
        certainty: Certainty = Certainty.NONE,
        fullApprox: Boolean = certainty.tilde,
        plugged: Boolean = false,
    ): HeadBlock {
        val t = certainty.prefix
        val about = if (certainty.tilde) "About " else ""
        if (charging) {
            if (alarmLevel != null && minutesToTarget != null) {
                val at = clock(nowMs + minutesToTarget * 60_000L)
                return HeadBlock(t + at, "$alarmLevel% at", false, "$about$alarmLevel% at $at${certainty.descriptionSuffix}")
            }
            if (fullEtaMs != null) {
                val ft = if (fullApprox) "~" else ""
                val fAbout = if (fullApprox) "About " else ""
                val left = ChargeEta.minutesLeft(fullEtaMs, nowMs)
                if (left < 60) return HeadBlock("$ft${duration(left, compact = true)}", "full in", false, "${fAbout}full in ${durationWords(left)}")
                val at = clock(fullEtaMs)
                return HeadBlock(ft + at, "full at", false, "${if (fullApprox) "About full" else "Full"} at $at")
            }
            // At 100 % on the charger the word is "full · on charger", as in the title and the cells.
            val word = ChargeDisplay.lowerText(ChargeDisplay.of(level, true))
            return HeadBlock("$level%", word.orEmpty(), false, "$level%, $word")
        }
        // On power and holding below 100 %: no countdown to a target, the word is "plugged in".
        if (plugged && !charging) {
            val word = ChargeDisplay.lowerText(ChargeDisplay.of(level, false, plugged = true))
            return HeadBlock("$level%", word.orEmpty(), false, "$level%, $word")
        }
        if (minutesToTarget != null && targetLevel != null) {
            val label = if (low && targetLevel <= 5) "to off" else "to $targetLevel%"
            return HeadBlock(
                t + duration(minutesToTarget, compact = true), label, low,
                "$about${durationWords(minutesToTarget)} $label${certainty.descriptionSuffix}",
            )
        }
        return HeadBlock("$level%", "battery", low, "$level%")
    }

    /** "1,612" style grouping that does not depend on the device's locale. */
    private fun grouped(n: Int): String = "%,d".format(Locale.US, n)

    /** Signed current: "+1,612 mA" charging, "−412 mA" discharging (a real minus sign). */
    fun current(ma: Int): String = (if (ma >= 0) "+" else "−") + grouped(kotlin.math.abs(ma)) + " mA"

    /** Stats line segments: "31.4 °C", "−412 mA", "health 87%", "screen 2 h 31 min"; a hot phone reads "44.8 °C hot". */
    fun stats(
        tempC: Float?, currentMa: Int?, healthPct: Float?, screenOnMs: Long?, charging: Boolean,
        facts: StatsFacts = StatsFacts.FOUR,
        tempUnit: TempUnit = TempUnit.CELSIUS,
        currentUnit: CurrentUnit = CurrentUnit.MA,
        voltageMv: Int? = null,
        capacityMah: Double? = null,
    ): List<String> = buildList {
        tempC?.let { add(UnitFormat.formatTemp(it, tempUnit) + if (it >= HOT_C) " hot" else "") }
        if (facts != StatsFacts.TWO) currentMa?.let { add(UnitFormat.formatCurrent(it, voltageMv, currentUnit, capacityMah)) }
        healthPct?.let { add("health ${it.toInt()}%") }
        if (facts == StatsFacts.FOUR && !charging) screenOnMs?.let { add("screen ${minutesText((it / 60_000L).toInt())}") }
    }

    /** The two marks under the strip, in full: where the current run began, and what is predicted. */
    fun marks(
        charging: Boolean,
        history: HistorySummary,
        currentMa: Int?,
        prediction: String?,
        alarmLevel: Int?,
        minutesToTarget: Int?,
        fullEtaMs: Long?,
        nowMs: Long,
        clock: (Long) -> String,
        certainty: Certainty = Certainty.NONE,
    ): Pair<String, String> =
        markSteps(charging, history, currentMa, prediction, alarmLevel, minutesToTarget, fullEtaMs, nowMs, clock, certainty)
            .let { it.fullStart to it.fullEnd }

    /**
     * Every form of the two marks for [NotificationFit.marks] to pick from: full start ("unplugged
     * 19:05", "plugged 19:02 · +1,612 mA") or short ("since 19:05"); full end ("30% at 23:40 · 10% at
     * 01:05 · ±14 m") or short, with only the first time ("30% at 23:40 · ±14 m").
     */
    fun markSteps(
        charging: Boolean,
        history: HistorySummary,
        currentMa: Int?,
        prediction: String?,
        alarmLevel: Int?,
        minutesToTarget: Int?,
        fullEtaMs: Long?,
        nowMs: Long,
        clock: (Long) -> String,
        certainty: Certainty = Certainty.NONE,
        currentText: (Int) -> String = ::current,
        fullApprox: Boolean = certainty.tilde,
    ): NotificationFit.MarkSteps {
        val verb = if (charging) "plugged" else "unplugged"
        val oldest = history.firstSampleMs
        val (base, short) = when {
            history.runStartMs == null -> "" to ""
            history.runComplete -> "$verb ${clock(history.runStartMs)}" to "since ${clock(history.runStartMs)}"
            oldest != null && nowMs - oldest < 24 * 3_600_000L - 30 * 60_000L ->
                "recording since ${clock(oldest)}" to "since ${clock(oldest)}"
            else -> "$verb 24 h+ ago" to "24 h+ ago"
        }
        val left = if (charging && currentMa != null && base.isNotEmpty()) "$base · ${currentText(currentMa)}" else base
        val t = certainty.prefix
        val alarmPart = if (alarmLevel != null && minutesToTarget != null) "$alarmLevel% at $t${clock(nowMs + minutesToTarget * 60_000L)}" else null
        val parts = if (charging) {
            // While learning the second time is dropped to make room for the learning note.
            listOfNotNull(alarmPart, fullEtaMs?.let { ChargeEta.fullText(it, nowMs, fullApprox, clock, capital = false) }.takeIf { !certainty.tilde || alarmPart == null })
        } else listOf(offOrTarget(prediction.orEmpty(), certainty.tilde)).filter { it.isNotEmpty() }
        fun end(p: List<String>): String {
            val body = p.joinToString(" · ")
            return if (body.isNotEmpty() && certainty.marksSuffix.isNotEmpty()) "$body · ${certainty.marksSuffix}" else body
        }
        return NotificationFit.MarkSteps(left, short, end(parts), end(parts.take(1)))
    }

    /**
     * A time for the marks: just the clock, with the weekday ("Sun 13:08") when [ms] is a day or more
     * from [nowMs]. [clock] formats the time of day and [day] the weekday.
     */
    fun clockLabel(ms: Long, nowMs: Long, clock: (Long) -> String, day: (Long) -> String): String =
        if (kotlin.math.abs(ms - nowMs) >= 24 * 3_600_000L) "${day(ms)} ${clock(ms)}" else clock(ms)

    /** "30% at 23:40" stays (with "~" when learning); a near-zero target reads "off 19:33". */
    private fun offOrTarget(prediction: String, tilde: Boolean): String {
        val target = targetOf(prediction)
        if (target == null || target > 5 || !prediction.contains(" at ")) return withTilde(prediction, tilde)
        return "off ${if (tilde) "~" else ""}${prediction.substringAfter(" at ")}"
    }

    /** "30% at 23:40" becomes "30% at ~23:40" when [tilde]. */
    fun withTilde(prediction: String, tilde: Boolean): String =
        if (tilde) prediction.replaceFirst(" at ", " at ~") else prediction

    /** The notification's title is kept at or under this many characters (HANDOVER §6 "Minimized"). */
    const val MINIMIZED_TITLE_MAX = 28

    /**
     * Content title for the one-line (minimized) form, most important first because the system cuts from
     * the end: "82% · 30% at 23:40", "64% charging · 80% at 19:52", "3% · 9 m left". No phone name, no
     * "±"; "~" before the time while learning. Falls back to the level alone when it would not fit.
     */
    fun minimizedTitle(
        level: Int?,
        charging: Boolean,
        low: Boolean,
        minutesToTarget: Int?,
        targetLevel: Int?,
        alarmLevel: Int?,
        fullEtaMs: Long?,
        nowMs: Long,
        clock: (Long) -> String,
        certainty: Certainty = Certainty.NONE,
        fullApprox: Boolean = certainty.tilde,
        plugged: Boolean = false,
    ): String {
        if (level == null) return "battery-sync"
        val t = certainty.prefix
        val head = ChargeDisplay.lowerText(ChargeDisplay.of(level, charging, plugged = plugged))?.let { "$level% $it" } ?: "$level%"
        val tail = when {
            ChargeDisplay.plug(ChargeDisplay.of(level, charging, plugged = plugged)) -> null
            charging && alarmLevel != null && minutesToTarget != null -> "$alarmLevel% at $t${clock(nowMs + minutesToTarget * 60_000L)}"
            charging && fullEtaMs != null -> ChargeEta.fullText(fullEtaMs, nowMs, fullApprox, clock, capital = false)
            charging -> null
            minutesToTarget != null && low && (targetLevel == null || targetLevel <= 5) -> "$t${duration(minutesToTarget)} left"
            minutesToTarget != null && targetLevel != null -> "$targetLevel% at $t${clock(nowMs + minutesToTarget * 60_000L)}"
            else -> null
        } ?: return head
        val full = "$head · $tail"
        return if (full.length <= MINIMIZED_TITLE_MAX) full else head
    }

    /** Sub text while charging: the full time first ("Full ~17:35 · 4 devices"), then the usual sub text. */
    fun chargingSubText(rows: List<NotifRow>, fullAtMs: Long?, fullApprox: Boolean, nowMs: Long, clock: (Long) -> String): String =
        listOfNotNull(fullAtMs?.let { ChargeEta.fullText(it, nowMs, fullApprox, clock) }, minimizedSubText(rows).takeIf { it != "no other devices" || fullAtMs == null })
            .joinToString(" \u00B7 ")

    /**
     * Sub text of the header and of the one-line form (Round 4): the number of connected devices, never a device name:
     * "4 devices", "1 device", "no other devices" (nothing known) or "no devices connected" (all away).
     */
    fun minimizedSubText(rows: List<NotifRow>): String {
        if (rows.isEmpty()) return "no other devices"
        return when (val n = connectedCount(rows)) {
            0 -> "no devices connected"
            1 -> "1 device"
            else -> "$n devices"
        }
    }

    /** Minutes in an age line such as "3h ago", "17m ago", "2d ago"; "now ago" and anything unreadable count as 0 / very old. */
    private fun ageMinutes(line: String): Int {
        if (line == "now ago") return 0
        val m = Regex("^(\\d+)([mhd]) ago$").matchEntire(line) ?: return Int.MAX_VALUE
        val n = m.groupValues[1].toInt()
        return when (m.groupValues[2]) { "m" -> n; "h" -> n * 60; else -> n * 1440 }
    }

    /** The status-bar chip text while charging ("19:52"): the alarm time, else the full time ("17:35", "40 min" under an hour), else null. */
    fun shortCriticalText(
        charging: Boolean,
        minutesToTarget: Int?,
        alarmLevel: Int?,
        fullEtaMs: Long?,
        nowMs: Long,
        clock: (Long) -> String,
    ): String? = when {
        !charging -> null
        alarmLevel != null && minutesToTarget != null -> clock(nowMs + minutesToTarget * 60_000L)
        fullEtaMs != null -> ChargeEta.chipText(fullEtaMs, nowMs, clock)
        else -> null
    }

    /** The current plug-state run and the screen-on time inside it. [samples] oldest first. */
    fun summarise(samples: List<HistorySample>, nowMs: Long): HistorySummary {
        if (samples.isEmpty()) return HistorySummary(null, false, null, null)
        val cur = samples.last().charging
        var i = samples.lastIndex
        while (i >= 0 && samples[i].charging == cur) i--
        val start = samples[i + 1].timestampMs
        val run = samples.subList(i + 1, samples.size)
        var anyScreen = false
        var screen = 0L
        for (k in run.indices) {
            val s = run[k]
            if (s.screenOn != null) anyScreen = true
            if (s.screenOn == true) {
                val next = run.getOrNull(k + 1)?.timestampMs ?: nowMs
                screen += (next - s.timestampMs).coerceIn(0L, MAX_SCREEN_GAP_MS)
            }
        }
        return HistorySummary(start, i >= 0, samples.first().timestampMs, if (anyScreen) screen else null)
    }

    /** Samples of the strip window ([STRIP_WINDOW_MS] before [nowMs]). */
    fun inWindow(samples: List<HistorySample>, nowMs: Long, windowMs: Long = STRIP_WINDOW_MS): List<HistorySample> =
        samples.filter { it.timestampMs >= nowMs - windowMs && it.timestampMs <= nowMs }

    /**
     * Thins [samples] to roughly [maxPoints] by keeping the last sample of each time bucket, and always
     * the first, the last and both sides of every charging change, so the line and its segments stay true.
     */
    fun downsample(samples: List<HistorySample>, maxPoints: Int): List<HistorySample> {
        if (samples.size <= maxPoints || maxPoints < 2) return samples
        val span = (samples.last().timestampMs - samples.first().timestampMs).coerceAtLeast(1)
        val bucket = span / maxPoints + 1
        val keep = BooleanArray(samples.size)
        keep[0] = true
        keep[samples.lastIndex] = true
        for (i in 1 until samples.size) {
            if (samples[i].charging != samples[i - 1].charging) { keep[i] = true; keep[i - 1] = true }
            val next = samples[minOf(i + 1, samples.lastIndex)]
            if ((samples[i].timestampMs - samples.first().timestampMs) / bucket != (next.timestampMs - samples.first().timestampMs) / bucket) keep[i] = true
        }
        return samples.filterIndexed { i, _ -> keep[i] }
    }

    /** Charging spans [from, to] in ms inside [samples] (oldest first); a run open at the end ends at [nowMs]. */
    fun chargingSpans(samples: List<HistorySample>, nowMs: Long): List<LongRange> {
        val out = mutableListOf<LongRange>()
        var from: Long? = null
        for (s in samples) {
            if (s.charging && from == null) from = s.timestampMs
            if (!s.charging && from != null) { out += from..s.timestampMs; from = null }
        }
        if (from != null) out += from..nowMs.coerceAtLeast(from)
        return out
    }
}
