package com.rehansyed.batterysync.perapp

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.rehansyed.batterysync.shared.AppEvent
import com.rehansyed.batterysync.shared.AppUsageMath

/** Foreground time per app from UsageStatsManager events; needs usage access. Everything stays on the phone. */
class AppUsageSource(private val context: Context) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private val pm = context.packageManager

    /** Foreground milliseconds per package between [fromMs] and [toMs]; empty when access is missing. */
    fun foreground(fromMs: Long, toMs: Long): Map<String, Long> {
        val usm = usm ?: return emptyMap()
        val events = mutableListOf<AppEvent>()
        runCatching {
            val e = usm.queryEvents(fromMs, toMs)
            val ev = UsageEvents.Event()
            while (e.hasNextEvent()) {
                e.getNextEvent(ev)
                val type = when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> AppEvent.START
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> AppEvent.STOP
                    else -> continue
                }
                events += AppEvent(ev.packageName, ev.className ?: "", type, ev.timeStamp)
            }
        }
        return AppUsageMath.foregroundMs(events, fromMs, toMs)
    }

    /** The app's name as the launcher shows it; a prettified package name only as the last resort. */
    fun label(pkg: String): String =
        runCatching { pm.getApplicationInfo(pkg, 0).let { pm.getApplicationLabel(it).toString() } }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: prettyPackage(pkg)

    internal companion object {
        private val PREFIXES = listOf("com.google.android.apps.", "com.google.android.", "com.android.", "com.")

        /** "com.google.android.apps.nexuslauncher" becomes "Nexuslauncher"; only used when no label resolves. */
        fun prettyPackage(pkg: String): String {
            val trimmed = PREFIXES.firstOrNull { pkg.startsWith(it) }?.let { pkg.removePrefix(it) } ?: pkg
            return trimmed.substringAfterLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }
}
