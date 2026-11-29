package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One reading as exported. */
data class ExportReading(
    val deviceId: String, val timestampMs: Long, val level: Int, val chargeState: String,
    val currentMa: Int?, val voltageMv: Int?, val temperatureC: Float?, val screenOn: Boolean?, val source: String,
)

/** One finished charge session as exported. */
data class ExportSession(
    val deviceId: String, val method: String, val startMs: Long, val endMs: Long,
    val startLevel: Int, val endLevel: Int, val chargedMah: Double,
)

/** How long readings are kept (Data, units and charts). */
enum class HistoryKeep(val days: Int?, val label: String) {
    MONTHS_3(90, "3 months"), YEAR(365, "1 year"), FOREVER(null, "Forever");

    companion object {
        fun parse(name: String?): HistoryKeep = entries.firstOrNull { it.name == name } ?: YEAR
    }
}

/** Phone page chart range. */
enum class TodayRange(val hours: Int, val label: String) {
    H6(6, "6 h"), H24(24, "24 h"), D3(72, "3 days");

    companion object {
        fun parse(hours: Int?): TodayRange = entries.firstOrNull { it.hours == hours } ?: H24
    }
}

/** CSV text of the stored history: readings, a blank line, then charge sessions. Times are UTC ISO-8601. */
object HistoryExport {
    private val iso = DateTimeFormatter.ISO_INSTANT

    const val READINGS_HEADER = "device,time_utc,time_ms,level_pct,charge_state,current_ma,voltage_mv,temperature_c,screen_on,source"
    const val SESSIONS_HEADER = "device,method,start_utc,end_utc,start_ms,end_ms,start_level_pct,end_level_pct,charged_mah"

    /** Quotes a field that holds a comma, quote or line break, doubling quotes (RFC 4180). */
    fun field(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun time(ms: Long) = iso.format(Instant.ofEpochMilli(ms).atOffset(ZoneOffset.UTC))

    fun readingLine(r: ExportReading): String = listOf(
        field(r.deviceId), time(r.timestampMs), r.timestampMs.toString(), r.level.toString(), field(r.chargeState),
        r.currentMa?.toString().orEmpty(), r.voltageMv?.toString().orEmpty(),
        r.temperatureC?.let { "%.1f".format(Locale.US, it) }.orEmpty(), r.screenOn?.toString().orEmpty(), field(r.source),
    ).joinToString(",")

    fun sessionLine(s: ExportSession): String = listOf(
        field(s.deviceId), field(s.method), time(s.startMs), time(s.endMs), s.startMs.toString(), s.endMs.toString(),
        s.startLevel.toString(), s.endLevel.toString(), "%.1f".format(Locale.US, s.chargedMah),
    ).joinToString(",")

    /** Appends the whole file to [out]; sections are separated by one blank line, lines end with CRLF. */
    fun write(out: Appendable, readings: Sequence<ExportReading>, sessions: List<ExportSession>) {
        out.append("# readings\r\n").append(READINGS_HEADER).append("\r\n")
        readings.forEach { out.append(readingLine(it)).append("\r\n") }
        out.append("\r\n# charge sessions\r\n").append(SESSIONS_HEADER).append("\r\n")
        sessions.forEach { out.append(sessionLine(it)).append("\r\n") }
    }

    fun text(readings: List<ExportReading>, sessions: List<ExportSession>): String =
        StringBuilder().also { write(it, readings.asSequence(), sessions) }.toString()
}
