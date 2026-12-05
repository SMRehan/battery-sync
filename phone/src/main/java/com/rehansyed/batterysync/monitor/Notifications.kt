package com.rehansyed.batterysync.monitor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.CellExtra
import com.rehansyed.batterysync.shared.CellPlan
import com.rehansyed.batterysync.shared.ChargeDisplay
import com.rehansyed.batterysync.shared.ChargingFill
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DisplayRules
import com.rehansyed.batterysync.shared.Certainty
import com.rehansyed.batterysync.shared.DisplayUnits
import com.rehansyed.batterysync.shared.HeadBlock
import com.rehansyed.batterysync.shared.LiveMode
import com.rehansyed.batterysync.shared.LiveNotification
import com.rehansyed.batterysync.shared.HistorySample
import com.rehansyed.batterysync.shared.MoreCell
import com.rehansyed.batterysync.shared.NotifCell
import com.rehansyed.batterysync.shared.NotifLayout
import com.rehansyed.batterysync.shared.NotifRow
import com.rehansyed.batterysync.shared.NotificationCells
import com.rehansyed.batterysync.shared.NotificationFit
import com.rehansyed.batterysync.shared.NotificationRows
import com.rehansyed.batterysync.shared.NotificationText
import com.rehansyed.batterysync.ui.MainActivity
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Everything the ongoing notification shows, as plain data (strings come from [NotificationText]),
 * so [Notifications.ongoing] only has to draw it.
 */
data class NotifModel(
    val phone: BatteryState?,
    /** Phone is charging and the reading is live. */
    val charging: Boolean,
    /** Alarm level still pending this session, or null. */
    val alarmLevel: Int?,
    val fullEtaMs: Long?,
    /** True while the full time carries "~". */
    val fullApprox: Boolean,
    /** "Pixel 8 · 82%", with a state word only when not ordinary discharging ("· charging", "· hot", "· low"). */
    val title: String,
    /** Other devices that fit [NotifLayout.textLines] lines, "+N" for the rest; stale ones carry their age. */
    val text: String,
    /** The collapsed view's line: the number of connected devices ("2 devices"), not a device name. */
    val collapsedText: String,
    /** The block at the end of the head row; null before the first reading. */
    val block: HeadBlock?,
    /** Other devices: connected plus those that left in the last 6 h, ordered, buds merged, case shown. */
    val rows: List<NotifRow>,
    /** The device cells of the expanded view: priority order, how many fit, the "+N more" cell and the columns. */
    val cells: CellPlan,
    val markStart: String,
    val markEnd: String,
    /** The phone's own stats, the expanded view's head text: "31.4 °C · −412 mA · health 87% · screen 2 h 31 min". */
    val stats: String,
    /** Minutes to the prediction target, counted from [nowMs] rather than from the reading. */
    val minutesToTarget: Int?,
    val targetLevel: Int?,
    val nowMs: Long,
    /** What stays at the current font scale. */
    val layout: NotifLayout,
    /** Content title for the one-line form: "82% · 30% at 23:40" (HANDOVER §6 "Minimized"). */
    val minimizedTitle: String = "",
    /** Sub text for the one-line form: "Wireless controller 12%", "2 away · 1 h ago", "4 devices". */
    val subText: String = "",
    /** Phone state behind the status-bar small icon. */
    val phoneState: PhoneState = PhoneState.NORMAL,
    /** The phone is critical (red block), also while plugged in and holding; the plug glyph and words stay. */
    val critical: Boolean = false,
)

/** The phone's state as the status-bar small icon shows it. Accessories never change it. */
enum class PhoneState {
    NORMAL, CHARGING, LOW,

    /** On the charger and full, or plugged in and holding at any level ([ChargeDisplay.plug]): the small icon carries the plug, not the bolt. */
    FULL,
}

/** The status-bar small icon for [state]. A pure choice of the phone's state, so the icon only swaps when the state changes. */
internal fun smallIconFor(state: PhoneState): Int = when (state) {
    PhoneState.FULL -> R.drawable.ic_stat_phone_full
    PhoneState.CHARGING -> R.drawable.ic_stat_phone_charging
    PhoneState.LOW -> R.drawable.ic_stat_phone_low
    PhoneState.NORMAL -> R.drawable.ic_stat_phone
}

/**
 * One silent ongoing notification (the foreground service) plus short heads-up alerts that
 * clear after a minute (DESIGN.md "Notification", HANDOVER §6).
 *
 * Normally a custom view (DecoratedCustomViewStyle): a head row collapsed; head (title, the phone's
 * stats line), strip, marks and device cells expanded (HANDOVER §6 "Round 4 layout"). Charging on Android 16+: the same notification becomes a
 * Notification.ProgressStyle Live Update. "Hide for 1 h" swaps in a one-line notification (a
 * foreground service's notification cannot be removed).
 */
object Notifications {
    /** Default importance but silent, so Android 16 can promote the notification (low would fold it into Silent). */
    const val CHANNEL_STATUS = "status2"

    /** Earlier low-importance channel; an existing channel's importance cannot be raised, so it is replaced. */
    private const val CHANNEL_STATUS_LEGACY = "status"
    const val CHANNEL_STATUS_MIN = "status_min"
    const val CHANNEL_ALERTS = "alerts"
    const val ONGOING_ID = 1

    /** The [GROUP_STATUS] summary; the system shows a group with one child as that child alone. */
    const val STATUS_SUMMARY_ID = 2

    /**
     * The ongoing notification's own group, with a summary ([statusSummary]). Android 16 force-groups a group child
     * without a summary like an ungrouped notification, so without one it was aggregated with the update notice and
     * the alerts: the lock screen and the always-on display showed only the group's header, and snoozing another
     * notice took it along. The alerts keep their summary-less group and are still auto-grouped as before.
     */
    const val GROUP_STATUS = "bs.status"
    const val GROUP_ALERTS = "bs.alerts"

    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING (API 36), by name so the build does not depend on the SDK's exact surface. */
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

    const val ACTION_REFRESH = "com.rehansyed.batterysync.notif.REFRESH"
    const val ACTION_HIDE = "com.rehansyed.batterysync.notif.HIDE"
    const val ACTION_SHOW = "com.rehansyed.batterysync.notif.SHOW"
    const val ACTION_SKIP_ALARM = "com.rehansyed.batterysync.notif.SKIP_ALARM"

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.channel_status_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS_MIN, context.getString(R.string.channel_status_hidden), NotificationManager.IMPORTANCE_MIN).apply {
                description = context.getString(R.string.channel_status_hidden_desc)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.channel_alerts_desc)
            },
        )
        deleteLegacyChannel(context)
    }

    /**
     * Removes the old low-importance status channel. The system refuses while a foreground
     * service's notification still sits in it, so this is tried again once the service has
     * posted on [CHANNEL_STATUS].
     */
    fun deleteLegacyChannel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).deleteNotificationChannel(CHANNEL_STATUS_LEGACY) }
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionIntent(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        context, action.hashCode(), Intent(action).setComponent(ComponentName(context, NotificationActionReceiver::class.java)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun action(context: Context, icon: Int, label: String, action: String): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(context, icon), label, actionIntent(context, action)).build()

    private fun time(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    private fun weekday(ms: Long): String =
        Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEE"))

    /** Collects the plain data for the ongoing notification (no Android views). */
    fun model(
        phone: BatteryState?,
        others: List<BatteryState>,
        prediction: String?,
        alarmLevel: Int?,
        nowMs: Long,
        fullEtaMs: Long? = null,
        history: List<HistorySample> = emptyList(),
        layout: NotifLayout = NotifLayout.forFontScale(1f),
        certainty: Certainty = Certainty.NONE,
        measure: NotificationMeasure? = null,
        units: DisplayUnits = DisplayUnits(),
        fullApprox: Boolean = true,
        cellExtras: Map<String, CellExtra> = emptyMap(),
        signals: com.rehansyed.batterysync.shared.DevicePriority.Signals = com.rehansyed.batterysync.shared.DevicePriority.Signals.NONE,
    ): NotifModel {
        val rows = NotificationRows.build(others, nowMs)
        val cells = NotificationCells.plan(NotificationCells.build(others, nowMs, ::time, units, cellExtras, signals), layout)
        val charging = phone != null && DisplayRules.displayCharging(phone, nowMs)
        // On power and holding (BatteryManager NOT_CHARGING): the plug, "plugged in", at any level.
        val plugged = phone != null && DisplayRules.displayPlugged(phone, nowMs)
        val alarm = alarmLevel?.takeIf { phone != null && charging && it > phone.level }
        // The reading's countdown, moved on to now (the notification can be rebuilt between readings).
        val minutes = phone?.minutesToTarget?.let { (it - (nowMs - phone.timestampMs) / 60_000L).toInt().coerceAtLeast(0) }
        val target = if (charging) alarm else NotificationText.targetOf(prediction ?: phone?.nextPrediction)
        val summary = NotificationText.summarise(history, nowMs)
        val low = phone != null && !charging && !plugged && DisplayRules.family(phone, nowMs) == DisplayRules.Family.LOW
        val block = phone?.let {
            NotificationText.block(it.level, charging, low, minutes, target, alarm, fullEtaMs, nowMs, ::time, certainty, fullApprox, plugged)
        }
        // Times in the marks and the one-line title carry the weekday when a day or more away.
        val markClock: (Long) -> String = { NotificationText.clockLabel(it, nowMs, ::time, ::weekday) }
        val steps = phone?.let {
            NotificationText.markSteps(charging, summary, it.currentMa, prediction ?: it.nextPrediction, alarm, minutes, fullEtaMs, nowMs, markClock, certainty,
                currentText = { ma -> units.current(ma, it.voltageMv) }, fullApprox = fullApprox)
        }
        val (start, end) = when {
            steps == null -> "" to ""
            measure == null -> steps.fullStart to steps.fullEnd
            else -> NotificationFit.marks(steps, measure.marksMeasure, measure.marksWidthPx, measure.marksGapPx, layout.marksFromShort)
        }
        val headWidth = measure?.headWidthPx(block, layout) ?: 0f
        fun headText(lines: Int) = NotificationText.headText(rows, measure?.headMeasure, headWidth, lines)
        val stats = phone?.let { NotificationText.stats(it.temperatureC, it.currentMa, it.healthPct, summary.screenOnMs, charging, layout.stats, units.temp, units.current, it.voltageMv, units.capacityMah).joinToString(" · ") }.orEmpty()
        return NotifModel(
            phone, charging, alarm, fullEtaMs, fullApprox,
            title = phone?.name.let { name ->
                if (layout.shortTitle) NotificationText.shortTitle(name ?: "battery-sync", phone?.level, charging, phone?.temperatureC, low, plugged)
                else NotificationText.title(name ?: "battery-sync", phone?.level, charging, phone?.temperatureC, low, plugged)
            },
            text = headText(layout.textLines), collapsedText = NotificationText.connectedText(rows),
            block = block, rows = rows, cells = cells,
            markStart = start, markEnd = end, stats = stats, minutesToTarget = minutes, targetLevel = target, nowMs = nowMs, layout = layout,
            minimizedTitle = NotificationText.minimizedTitle(phone?.level, charging, low, minutes, target, alarm, fullEtaMs, nowMs, markClock, certainty, fullApprox, plugged),
            subText = if (charging) NotificationText.chargingSubText(rows, fullEtaMs, fullApprox, nowMs, ::time) else NotificationText.minimizedSubText(rows),
            critical = phone != null && DisplayRules.family(phone, nowMs) == DisplayRules.Family.LOW,
            phoneState = when {
                phone != null && ChargeDisplay.plug(ChargeDisplay.of(phone, nowMs)) -> PhoneState.FULL
                charging -> PhoneState.CHARGING
                low -> PhoneState.LOW
                else -> PhoneState.NORMAL
            },
        )
    }

    /**
     * @param alarmLevel the charge alarm level, or null when the alarm is off for this session
     *   (disabled in settings, already fired, or "Skip alarm" was pressed).
     * @param fullEtaMs when the phone will reach 100% (charging), if known.
     * @param hiddenUntilMs when after [nowMs], the minimal "hidden" form shows instead.
     * @param history stored phone readings, oldest first (about a day), for the strip, marks and screen time.
     * @param cellExtras time left per device id for the cells' second line; without one a discharging accessory uses its own countdown.
     */
    fun ongoing(
        context: Context,
        phone: BatteryState?,
        others: List<BatteryState>,
        prediction: String?,
        alarmLevel: Int?,
        nowMs: Long,
        fullEtaMs: Long? = null,
        hiddenUntilMs: Long = 0L,
        history: List<HistorySample> = emptyList(),
        certainty: Certainty = Certainty.NONE,
        liveMode: LiveMode = LiveMode.CHARGING,
        units: DisplayUnits = DisplayUnits(),
        fullApprox: Boolean = true,
        cellExtras: Map<String, CellExtra> = emptyMap(),
        signals: com.rehansyed.batterysync.shared.DevicePriority.Signals = com.rehansyed.batterysync.shared.DevicePriority.Signals.NONE,
    ): Notification {
        if (hiddenUntilMs > nowMs) return hidden(context, hiddenUntilMs)
        val m = model(
            phone, others, prediction, alarmLevel, nowMs, fullEtaMs, history,
            NotifLayout.forFontScale(context.resources.configuration.fontScale), certainty, NotificationMeasure(context), units, fullApprox,
            cellExtras, signals,
        )
        val level = phone?.level
        // Static monochrome icon chosen by the phone's state; it only differs (so only swaps) when that state changes.
        val smallIcon = smallIconFor(m.phoneState)
        val plan = if (phone == null) LiveNotification.plan(LiveMode.OFF, false, Build.VERSION.SDK_INT, false)
        else LiveNotification.plan(liveMode, m.charging, Build.VERSION.SDK_INT, canPostPromoted(context))
        val b = Notification.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(smallIcon)
            // Own explicit group (never a summary), so Android does not auto-group it under the alerts.
            .setGroup(GROUP_STATUS)
            .setSortKey("0")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            // Private: with "hide sensitive content" the lock screen and the always-on display show the public
            // version instead, which carries the phone line and a device count but no device names.
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(openApp(context))
            .addAction(action(context, R.drawable.ic_bs_refresh, "Refresh", ACTION_REFRESH))

        val live = !plan.customView && Build.VERSION.SDK_INT >= 36
        b.setPublicVersion(publicVersion(context, m, smallIcon, live))
        if (live) {
            // The full line names the other devices; the public version swaps them for a count.
            val devices = if (m.charging) m.text.takeIf { m.rows.isNotEmpty() } else m.text
            val sub = if (m.charging) m.markEnd else m.subText
            applyLive(context, b, m, phoneLine(m, devices), sub.ifEmpty { null })
        } else {
            // The standard fields are set in every state: the one-line (minimized) form and TalkBack use them (the lock screen shows the public version).
            b.setContentTitle(m.minimizedTitle).setContentText(m.collapsedText).setSubText(m.subText)
                .setStyle(Notification.DecoratedCustomViewStyle())
                .setCustomContentView(collapsedView(context, m))
                .setCustomBigContentView(expandedView(context, m, history))
        }
        if (m.charging && m.alarmLevel != null) {
            b.addAction(action(context, R.drawable.ic_bs_bolt, context.getString(R.string.action_skip_alarm), ACTION_SKIP_ALARM))
        } else {
            b.addAction(action(context, R.drawable.ic_bs_close, "Hide for 1 h", ACTION_HIDE))
        }
        if (level == null) b.setContentText("Monitoring")
        return b.build()
    }

    /** Title and text of the phone's line: the Live Update's title and text, and all the lock screen shows. */
    internal data class PhoneLine(val title: String, val text: String?)

    /**
     * The phone's line, shared by the ongoing notification and its public version so the two never disagree.
     * Charging: "Charging · 37%" and "+462 mA", then [devicesText] (see [NotificationText.chargingLive]).
     * Otherwise the one-line title ("82% · 30% at 23:40") and [devicesText]. Before the first reading, "Monitoring".
     * The notification passes the devices by name; the public version passes only their count.
     */
    internal fun phoneLine(m: NotifModel, devicesText: String?): PhoneLine {
        val phone = m.phone ?: return PhoneLine(m.minimizedTitle, "Monitoring")
        if (!m.charging) return PhoneLine(m.minimizedTitle, devicesText)
        val at = m.minutesToTarget?.let { time(m.nowMs + it * 60_000L) }
        val (title, text) = NotificationText.chargingLive(
            phone.level, phone.currentMa, devicesText, m.alarmLevel, at, m.fullEtaMs, m.fullApprox, m.nowMs, ::time,
        )
        return PhoneLine(title, text)
    }

    /**
     * What the lock screen and the always-on display show while "hide sensitive content" is on: the phone's
     * line ([phoneLine]) with the other devices as a count ("+3 devices"), never a device name. Same channel,
     * small icon, category, progress and Live Update request as the notification itself.
     */
    private fun publicVersion(context: Context, m: NotifModel, smallIcon: Int, live: Boolean): Notification {
        val p = Notification.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(smallIcon)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
        val line = phoneLine(m, NotificationText.deviceCountText(m.rows))
        val phone = m.phone
        if (live && Build.VERSION.SDK_INT >= 36 && phone != null) {
            applyLive(context, p, m, line, null)
        } else {
            p.setContentTitle(line.title).setContentText(line.text)
            if (phone != null) p.setProgress(100, phone.level.coerceIn(0, 100), false)
        }
        return p.build()
    }

    /**
     * Android 16+ Live Update, no custom view: [line] as title and text, a ProgressStyle bar at the level and the
     * status-bar chip. Charging: a point at the alarm level, the chip shows the alarm time, else the full time.
     * Otherwise (Live notification "Always"): the bar in the phone's (or the low) colour, chip "82%".
     */
    @RequiresApi(36)
    private fun applyLive(context: Context, b: Notification.Builder, m: NotifModel, line: PhoneLine, subText: String?) {
        val phone = m.phone ?: return
        b.setContentTitle(line.title).setContentText(line.text).setSubText(subText)
            .setStyle(if (m.charging) progressStyle(context, phone.level, m.alarmLevel) else standardStyle(context, phone.level, m.phoneState == PhoneState.LOW))
            .addExtras(android.os.Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        val chip = if (m.charging) NotificationText.shortCriticalText(true, m.minutesToTarget, m.alarmLevel, m.fullEtaMs, m.nowMs, ::time)
        else "${phone.level}%"
        chip?.let { b.setShortCriticalText(it) }
    }

    /** Not charging: the bar is the battery level in the phone's colour, or the low colour. */
    @RequiresApi(36)
    private fun standardStyle(context: Context, level: Int, low: Boolean): Notification.ProgressStyle {
        val fill = context.getColor(if (low) R.color.notif_low_fill else R.color.notif_self_fill)
        return Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(listOf(Notification.ProgressStyle.Segment(100).setColor(fill)))
            .setProgress(level.coerceIn(0, 100))
    }

    /**
     * The summary of [GROUP_STATUS], on [channelId] (the ongoing notification's channel, so both sit in the same shade
     * section). Silent and ongoing, with nothing sensitive in it; it is never drawn while the group has its one child.
     */
    fun statusSummary(context: Context, channelId: String): Notification =
        Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setGroup(GROUP_STATUS)
            .setGroupSummary(true)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setSortKey("0")
            .setContentTitle("battery-sync")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp(context))
            .build()

    /**
     * Posts the [GROUP_STATUS] summary for [ongoing] unless it is already showing on the same channel. Called right
     * before every post of the ongoing notification, so a summary that went missing comes back with the next update.
     */
    fun ensureStatusSummary(context: Context, ongoing: Notification) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = ongoing.channelId ?: CHANNEL_STATUS
        val showing = runCatching {
            nm.activeNotifications.any { it.id == STATUS_SUMMARY_ID && it.notification.channelId == channel }
        }.getOrDefault(false)
        if (!showing) runCatching { nm.notify(STATUS_SUMMARY_ID, statusSummary(context, channel)) }
    }

    /** Removes the [GROUP_STATUS] summary once the ongoing notification is gone (the service stopped). */
    fun cancelStatusSummary(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(STATUS_SUMMARY_ID) }
    }

    /** Whether Android lets the app post Live Updates (API 36+); true where the question does not exist. */
    private fun canPostPromoted(context: Context): Boolean =
        Build.VERSION.SDK_INT < LiveNotification.MIN_SDK ||
            runCatching { context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() }.getOrDefault(true)

    private fun hidden(context: Context, untilMs: Long): Notification =
        Notification.Builder(context, CHANNEL_STATUS_MIN)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setGroup(GROUP_STATUS)
            .setSortKey("0")
            .setContentTitle("battery-sync · hidden until ${time(untilMs)} · tap to show")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(actionIntent(context, ACTION_SHOW))
            .addAction(action(context, R.drawable.ic_bs_check, "Show", ACTION_SHOW))
            .build()

    @RequiresApi(36)
    private fun progressStyle(context: Context, level: Int, alarm: Int?): Notification.ProgressStyle {
        val fill = context.getColor(R.color.notif_self_fill)
        val track = context.getColor(R.color.notif_self_track)
        val segments = if (alarm != null && alarm in 1..99) {
            listOf(Notification.ProgressStyle.Segment(alarm).setColor(fill), Notification.ProgressStyle.Segment(100 - alarm).setColor(track))
        } else {
            listOf(Notification.ProgressStyle.Segment(100).setColor(fill))
        }
        return Notification.ProgressStyle()
            .setStyledByProgress(true)
            .setProgressSegments(segments)
            .setProgressPoints(if (alarm != null && alarm in 1..99) listOf(Notification.ProgressStyle.Point(alarm).setColor(context.getColor(R.color.notif_self_content))) else emptyList())
            .setProgress(level)
            .setProgressTrackerIcon(Icon.createWithResource(context, R.drawable.ic_bs_bolt))
    }

    // ---- RemoteViews ----

    private class Palette(
        @DrawableRes val track: Int, @DrawableRes val fill: Int, @DrawableRes val chargeFill: Int, @ColorRes val content: Int,
        /** The track with a radius of 12, for a device cell. */
        @DrawableRes val cellTrack: Int,
    ) {
        /** The stripes while the level is rising on a live reading, the flat fill otherwise. */
        fun fill(stripes: Boolean): Int = if (stripes) chargeFill else fill
    }

    private fun palette(f: DisplayRules.Family) = when (f) {
        DisplayRules.Family.SELF -> Palette(R.drawable.notif_track_self, R.drawable.notif_fill_self, R.drawable.notif_fill_self_chg, R.color.notif_self_content, R.drawable.notif_cell_track_self)
        DisplayRules.Family.DIRECT -> Palette(R.drawable.notif_track_direct, R.drawable.notif_fill_direct, R.drawable.notif_fill_direct_chg, R.color.notif_direct_content, R.drawable.notif_cell_track_direct)
        DisplayRules.Family.RELAYED -> Palette(R.drawable.notif_track_relayed, R.drawable.notif_fill_relayed, R.drawable.notif_fill_relayed_chg, R.color.notif_relayed_content, R.drawable.notif_cell_track_relayed)
        DisplayRules.Family.LOW -> Palette(R.drawable.notif_track_low, R.drawable.notif_fill_low, R.drawable.notif_fill_low_chg, R.color.notif_low_content, R.drawable.notif_cell_track_low)
        DisplayRules.Family.STALE -> Palette(R.drawable.notif_track_stale, R.drawable.notif_fill_stale, R.drawable.notif_fill_stale_chg, R.color.notif_stale_content, R.drawable.notif_cell_track_stale)
    }

    @DrawableRes
    private fun iconFor(kind: DeviceKind, stale: Boolean): Int = when (kind) {
        DeviceKind.PHONE -> if (stale) R.drawable.ic_bs_phoneoff else R.drawable.ic_bs_phone
        DeviceKind.WATCH -> if (stale) R.drawable.ic_bs_watchoff else R.drawable.ic_bs_watch
        DeviceKind.EARBUDS -> R.drawable.ic_bs_buds
        DeviceKind.HEADPHONES -> R.drawable.ic_bs_headphones
        DeviceKind.SPEAKER -> R.drawable.ic_bs_speaker
        DeviceKind.CAR -> R.drawable.ic_bs_car
        DeviceKind.CONTROLLER -> R.drawable.ic_bs_controller
        DeviceKind.STYLUS -> R.drawable.ic_bs_stylus
        DeviceKind.OTHER -> R.drawable.ic_bs_bluetooth
        DeviceKind.LAPTOP -> R.drawable.ic_bs_laptop
        DeviceKind.KEYBOARD -> R.drawable.ic_bs_keyboard
        DeviceKind.MOUSE -> R.drawable.ic_bs_mouse
    }

    /** Collapsed view = the head row. */
    private fun collapsedView(context: Context, m: NotifModel): RemoteViews =
        RemoteViews(context.packageName, R.layout.notif_head).also { head(context, it, m, collapsed = true, compactHead = m.layout.collapsedCompact) }

    /** Fills the head row (shared by the collapsed and the expanded view). */
    private fun head(context: Context, rv: RemoteViews, m: NotifModel, collapsed: Boolean = false, compactHead: Boolean = false) {
        rv.setTextViewText(R.id.notif_title, m.title)
        // Collapsed: the connected-device count. Expanded: the phone's own stats right under the title. Both one line.
        val text = if (collapsed) m.collapsedText else m.stats
        rv.setTextViewText(R.id.notif_text, text)
        rv.setInt(R.id.notif_text, "setMaxLines", 1)
        if (text.isEmpty()) rv.setViewVisibility(R.id.notif_text, View.GONE)
        val block = m.block
        if (block == null) {
            rv.setViewVisibility(R.id.notif_block, View.GONE)
            return
        }
        val p = palette(if (block.low || m.critical) DisplayRules.Family.LOW else DisplayRules.Family.SELF)
        val ink = context.getColor(p.content)
        rv.setInt(R.id.notif_block, "setBackgroundResource", p.track)
        rv.setImageViewResource(R.id.notif_block_fill, p.fill(ChargingFill.shows(m.charging, m.phone?.level ?: 0)))
        rv.setInt(R.id.notif_block_fill, "setImageLevel", (m.phone?.level ?: 0).coerceIn(0, 100) * 100)
        rv.setTextViewText(R.id.notif_block_num, block.num)
        rv.setTextColor(R.id.notif_block_num, ink)
        rv.setTextViewText(R.id.notif_block_label, block.label)
        rv.setTextColor(R.id.notif_block_label, ink)
        // Very large text: collapsed shows title and block number only; the label is in the description.
        if (compactHead) {
            rv.setViewVisibility(R.id.notif_block_label, View.GONE)
            rv.setViewVisibility(R.id.notif_text, View.GONE)
        }
        // Capped width (96dp, 136dp at 200% text): the text inside shortens with an ellipsis (Android 12+).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val (dp, capped) = NotificationMeasure(context).blockDp(block, m.layout)
            if (capped) rv.setViewLayoutWidth(R.id.notif_block, dp, android.util.TypedValue.COMPLEX_UNIT_DIP)
        }
        rv.setContentDescription(R.id.notif_block, block.description)
    }

    private fun expandedView(context: Context, m: NotifModel, history: List<HistorySample>): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.notif_expanded)
        head(context, rv, m)
        val phone = m.phone
        if (phone != null && m.layout.strip) {
            // Two image views, 51dp and 40dp (a RemoteViews height change needs Android 12): the layout picks one by font scale.
            val tall = m.layout.tallStrip
            val strip = if (tall) R.id.notif_strip else R.id.notif_strip_compact
            rv.setViewVisibility(if (tall) R.id.notif_strip_compact else R.id.notif_strip, View.GONE)
            rv.setImageViewBitmap(
                strip,
                NotificationStrip.render(
                    context, history, m.nowMs, phone.level, m.minutesToTarget, m.targetLevel, alarmMarker = m.charging && m.alarmLevel != null,
                    heightDp = if (tall) NotificationStrip.HEIGHT_DP else NotificationStrip.COMPACT_HEIGHT_DP,
                ),
            )
            rv.setTextViewText(R.id.notif_mark_start, m.markStart)
            rv.setTextViewText(R.id.notif_mark_end, m.markEnd)
        } else {
            rv.setViewVisibility(R.id.notif_strip, View.GONE)
            rv.setViewVisibility(R.id.notif_strip_compact, View.GONE)
            rv.setViewVisibility(R.id.notif_marks, View.GONE)
        }
        if (m.cells.isEmpty) {
            rv.setViewVisibility(R.id.notif_cells, View.GONE)
            rv.setViewVisibility(R.id.notif_more, View.VISIBLE)
            rv.setTextViewText(R.id.notif_more, "No other devices yet. Earbuds, headphones and your watch appear here when they connect.")
        } else {
            addCellGrid(context, rv, m.cells, m.layout)
        }
        return rv
    }

    /**
     * The device grid. RemoteViews has no grid and no adapters in a notification, so it is built with addView:
     * the vertical container [R.id.notif_cells] gets one [R.layout.notif_cell_row] per row (a horizontal
     * LinearLayout), and each row gets its cells (weight 1, 3dp gap view between two). A lone cell in the last of
     * two columns is followed by a gap and an empty filler so it keeps half the width. Each cell is its own RemoteViews,
     * so the ids inside never clash.
     */
    private fun addCellGrid(context: Context, rv: RemoteViews, plan: CellPlan, layout: NotifLayout) {
        val items: List<RemoteViews> = plan.cells.map { cellView(context, it, plan.columns, layout) } +
            listOfNotNull(plan.more?.let { moreCellView(context, it, layout) })
        // A re-applied update must not append a second set of rows to the container it already filled.
        rv.removeAllViews(R.id.notif_cells)
        for (rowItems in items.chunked(plan.columns)) {
            val row = RemoteViews(context.packageName, R.layout.notif_cell_row)
            rowItems.forEachIndexed { i, cell ->
                if (i > 0) row.addView(R.id.notif_cell_row, RemoteViews(context.packageName, R.layout.notif_cell_gap))
                row.addView(R.id.notif_cell_row, cell)
            }
            if (plan.columns == 2 && rowItems.size == 1) {
                row.addView(R.id.notif_cell_row, RemoteViews(context.packageName, R.layout.notif_cell_gap))
                row.addView(R.id.notif_cell_row, RemoteViews(context.packageName, R.layout.notif_cell_filler))
            }
            rv.addView(R.id.notif_cells, row)
        }
    }

    /** The cell's layout: two lines, or one (30dp) when the font scale drops the stat line. */
    private fun cellLayout(layout: NotifLayout) = if (layout.cellStat) R.layout.notif_cell else R.layout.notif_cell_compact

    /** One device cell: track and fill (clip drawable, stripes while charging) in the family, the icon with its badge, name, level and the stat line. */
    private fun cellView(context: Context, cell: NotifCell, columns: Int, layout: NotifLayout): RemoteViews {
        val p = palette(cell.family)
        val ink = context.getColor(p.content)
        val rv = RemoteViews(context.packageName, cellLayout(layout))
        rv.setInt(R.id.notif_cell, "setBackgroundResource", p.cellTrack)
        rv.setImageViewResource(R.id.notif_cell_fill, p.fill(cell.stripes))
        rv.setInt(R.id.notif_cell_fill, "setImageLevel", cell.level.coerceIn(0, 100) * 100)
        rv.setImageViewResource(R.id.notif_icon, com.rehansyed.batterysync.shared.DeviceIcon.fromKey(cell.icon)?.let { com.rehansyed.batterysync.ui.iconRes(it) } ?: iconFor(cell.kind, cell.stale))
        rv.setInt(R.id.notif_icon, "setColorFilter", ink)
        // Charging draws the bolt, full on the charger the plug mark (never a bolt at 100 %).
        val badge = com.rehansyed.batterysync.shared.StateBadges.of(cell.charging, cell.full, cell.low)?.let { com.rehansyed.batterysync.ui.badgeRes(it) }
            ?: if (cell.stale) R.drawable.ic_bs_unlinked else null
        if (badge != null) {
            rv.setViewVisibility(R.id.notif_badge, View.VISIBLE)
            rv.setImageViewResource(R.id.notif_badge, badge)
            rv.setInt(R.id.notif_badge, "setColorFilter", ink)
        }
        rv.setTextViewText(R.id.notif_name, cell.name)
        rv.setTextColor(R.id.notif_name, ink)
        rv.setTextViewText(R.id.notif_level, "${cell.level}%")
        rv.setTextColor(R.id.notif_level, ink)
        val stat = cell.statFor(columns)
        if (layout.cellStat && stat.isNotEmpty()) {
            rv.setTextViewText(R.id.notif_stat, stat)
            rv.setTextColor(R.id.notif_stat, ink)
        } else {
            rv.setViewVisibility(R.id.notif_stat, View.GONE)
        }
        rv.setContentDescription(R.id.notif_cell, cell.description)
        return rv
    }

    /** The neutral cell: "+3 more" and "2 with no level" on the stale track with no fill and no icon; the names are its content description. */
    private fun moreCellView(context: Context, more: MoreCell, layout: NotifLayout): RemoteViews {
        val p = palette(DisplayRules.Family.STALE)
        val rv = RemoteViews(context.packageName, cellLayout(layout))
        rv.setInt(R.id.notif_cell, "setBackgroundResource", p.cellTrack)
        rv.setViewVisibility(R.id.notif_cell_fill, View.GONE)
        rv.setViewVisibility(R.id.notif_icon_box, View.GONE)
        rv.setTextViewText(R.id.notif_name, more.text)
        rv.setTextColor(R.id.notif_name, context.getColor(p.content))
        rv.setViewVisibility(R.id.notif_level, View.GONE)
        rv.setViewVisibility(R.id.notif_stat, View.GONE)
        rv.setContentDescription(R.id.notif_cell, more.description)
        return rv
    }

    fun alert(context: Context, id: Int, title: String, text: String, iconRes: Int) {
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(iconRes)
            .setGroup(GROUP_ALERTS)
            .setSortKey("1")
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setTimeoutAfter(60_000)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openApp(context))
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java).notify(id, n) }
    }
}
