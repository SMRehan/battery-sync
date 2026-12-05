package com.rehansyed.batterysync.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.core.stringPreferencesKey
import com.rehansyed.batterysync.shared.CurrentUnit
import com.rehansyed.batterysync.shared.HistoryKeep
import com.rehansyed.batterysync.shared.LiveMode
import com.rehansyed.batterysync.shared.QuietHours
import com.rehansyed.batterysync.shared.TempUnit
import com.rehansyed.batterysync.shared.TodayRange
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

/** User settings. Defaults follow DESIGN.md and working_hypothesis.md. */
data class AppSettings(
    /** Charge alarm: notify when charging reaches this level. */
    val chargeAlarmLevel: Int = 80,
    val chargeAlarmEnabled: Boolean = true,
    /** "Charge again" prediction and alert level. */
    val chargeAgainLevel: Int = 30,
    /** "How long until empty" prediction level. */
    val emptyLevel: Int = 10,
    /** Heat alert threshold, °C. */
    val heatAlertC: Int = 40,
    /** Design capacity override for the phone, 0 = read from the system. */
    val designCapacityMah: Double = 0.0,
    /** Combined phone + watch complication mode on supported faces (decision 15). */
    val combinedComplication: Boolean = true,
    /** Sideload builds: check GitHub Releases once a day (GitHub sees the phone's IP address). */
    val updateCheck: Boolean = true,
    /** Alert when the drain is above this phone's learned baseline (fixed 12 %/h until learned). */
    val highDrainAlert: Boolean = true,
    /** Ongoing notification as a Live Update with a status-bar chip (Android 16+). */
    val liveMode: LiveMode = LiveMode.CHARGING,
    /** Quiet hours: charge alarm and heat alerts are held back between these hours (low battery is not). */
    val quietHoursEnabled: Boolean = true,
    val quietStartHour: Int = 23,
    val quietEndHour: Int = 7,
    val quietStartMinute: Int = 0,
    val quietEndMinute: Int = 0,
    /** Alert when a connected accessory drops to its alert level. */
    val accessoryLowAlert: Boolean = true,
    /** Alert (at most every 12 h) when the Automate data source stops reporting after it had worked. */
    val sourceQuietAlert: Boolean = true,
    /** Data, units and charts: temperature and charge speed units (stored values stay °C and mA). */
    val tempUnit: TempUnit = TempUnit.CELSIUS,
    val currentUnit: CurrentUnit = CurrentUnit.MA,
    /** Phone page chart range in hours: 6, 24 or 72. */
    val todayRangeHours: Int = TodayRange.H24.hours,
    /** Temperature line and screen-on band on the charts. */
    val showTempLine: Boolean = true,
    val showScreenBand: Boolean = true,
    /** Daily (21:00) and weekly (Friday 18:00) summary notifications, off by default. */
    val dailySummary: Boolean = false,
    val weeklySummary: Boolean = false,
    /** Summaries without sound (the "summaries" channel); off uses a channel that makes the default sound. */
    val silentSummaries: Boolean = true,
    /** How long readings are kept. */
    val historyKeep: HistoryKeep = HistoryKeep.YEAR,
    /** Battery health method every surface shows ([com.rehansyed.batterysync.shared.HealthMethod] name); empty = automatic (device data first). */
    val healthMethodOverride: String = "",
    /** Watch charging screen turn ([com.rehansyed.batterysync.shared.ChargingRotation.Mode] name), sent to the watch. */
    val watchChargingRotation: String = com.rehansyed.batterysync.shared.ChargingRotation.Mode.DEFAULT.name,
    /** Leave devices that are not connected out of the home-screen widget (the app's lists keep them); off shows them greyed. */
    val hideDisconnectedOnWidget: Boolean = false,
) {
    /** Quiet window start, minutes of the day. */
    val quietStartMin: Int get() = QuietHours.minutes(quietStartHour, quietStartMinute)

    /** Quiet window end, minutes of the day. */
    val quietEndMin: Int get() = QuietHours.minutes(quietEndHour, quietEndMinute)
}

class SettingsStore(private val context: Context) {
    private object Keys {
        val alarmLevel = intPreferencesKey("charge_alarm_level")
        val alarmEnabled = booleanPreferencesKey("charge_alarm_enabled")
        val againLevel = intPreferencesKey("charge_again_level")
        val emptyLevel = intPreferencesKey("empty_level")
        val heat = intPreferencesKey("heat_alert_c")
        val design = doublePreferencesKey("design_capacity_mah")
        val combined = booleanPreferencesKey("combined_complication")
        val updates = booleanPreferencesKey("update_check")
        val highDrain = booleanPreferencesKey("high_drain_alert")
        val liveMode = stringPreferencesKey("live_notification_mode")
        val quietEnabled = booleanPreferencesKey("quiet_hours_enabled")
        val quietStart = intPreferencesKey("quiet_start_hour")
        val quietEnd = intPreferencesKey("quiet_end_hour")
        val quietStartMinute = intPreferencesKey("quiet_start_minute")
        val quietEndMinute = intPreferencesKey("quiet_end_minute")
        val accessoryLow = booleanPreferencesKey("accessory_low_alert")
        val sourceQuiet = booleanPreferencesKey("source_quiet_alert")
        val tempUnit = stringPreferencesKey("temp_unit")
        val currentUnit = stringPreferencesKey("current_unit")
        val todayRange = intPreferencesKey("today_range_hours")
        val tempLine = booleanPreferencesKey("show_temp_line")
        val screenBand = booleanPreferencesKey("show_screen_band")
        val dailySummary = booleanPreferencesKey("daily_summary")
        val weeklySummary = booleanPreferencesKey("weekly_summary")
        val silentSummaries = booleanPreferencesKey("silent_summaries")
        val historyKeep = stringPreferencesKey("history_keep")
        val healthMethod = stringPreferencesKey("health_method_override")
        val watchChargingRotation = stringPreferencesKey("watch_charging_rotation")
        val hideDisconnectedOnWidget = booleanPreferencesKey("hide_disconnected_on_widget")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[Keys.alarmLevel] = next.chargeAlarmLevel
            prefs[Keys.alarmEnabled] = next.chargeAlarmEnabled
            prefs[Keys.againLevel] = next.chargeAgainLevel
            prefs[Keys.emptyLevel] = next.emptyLevel
            prefs[Keys.heat] = next.heatAlertC
            prefs[Keys.design] = next.designCapacityMah
            prefs[Keys.combined] = next.combinedComplication
            prefs[Keys.updates] = next.updateCheck
            prefs[Keys.highDrain] = next.highDrainAlert
            prefs[Keys.liveMode] = next.liveMode.name
            prefs[Keys.quietEnabled] = next.quietHoursEnabled
            prefs[Keys.quietStart] = next.quietStartHour
            prefs[Keys.quietEnd] = next.quietEndHour
            prefs[Keys.quietStartMinute] = next.quietStartMinute
            prefs[Keys.quietEndMinute] = next.quietEndMinute
            prefs[Keys.accessoryLow] = next.accessoryLowAlert
            prefs[Keys.sourceQuiet] = next.sourceQuietAlert
            prefs[Keys.tempUnit] = next.tempUnit.name
            prefs[Keys.currentUnit] = next.currentUnit.name
            prefs[Keys.todayRange] = next.todayRangeHours
            prefs[Keys.tempLine] = next.showTempLine
            prefs[Keys.screenBand] = next.showScreenBand
            prefs[Keys.dailySummary] = next.dailySummary
            prefs[Keys.weeklySummary] = next.weeklySummary
            prefs[Keys.silentSummaries] = next.silentSummaries
            prefs[Keys.historyKeep] = next.historyKeep.name
            prefs[Keys.healthMethod] = next.healthMethodOverride
            prefs[Keys.watchChargingRotation] = next.watchChargingRotation
            prefs[Keys.hideDisconnectedOnWidget] = next.hideDisconnectedOnWidget
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            chargeAlarmLevel = this[Keys.alarmLevel] ?: d.chargeAlarmLevel,
            chargeAlarmEnabled = this[Keys.alarmEnabled] ?: d.chargeAlarmEnabled,
            chargeAgainLevel = this[Keys.againLevel] ?: d.chargeAgainLevel,
            emptyLevel = this[Keys.emptyLevel] ?: d.emptyLevel,
            heatAlertC = this[Keys.heat] ?: d.heatAlertC,
            designCapacityMah = this[Keys.design] ?: d.designCapacityMah,
            combinedComplication = this[Keys.combined] ?: d.combinedComplication,
            updateCheck = this[Keys.updates] ?: d.updateCheck,
            highDrainAlert = this[Keys.highDrain] ?: d.highDrainAlert,
            liveMode = LiveMode.parse(this[Keys.liveMode]),
            quietHoursEnabled = this[Keys.quietEnabled] ?: d.quietHoursEnabled,
            quietStartHour = this[Keys.quietStart] ?: d.quietStartHour,
            quietEndHour = this[Keys.quietEnd] ?: d.quietEndHour,
            quietStartMinute = this[Keys.quietStartMinute] ?: d.quietStartMinute,
            quietEndMinute = this[Keys.quietEndMinute] ?: d.quietEndMinute,
            accessoryLowAlert = this[Keys.accessoryLow] ?: d.accessoryLowAlert,
            sourceQuietAlert = this[Keys.sourceQuiet] ?: d.sourceQuietAlert,
            tempUnit = TempUnit.parse(this[Keys.tempUnit]),
            currentUnit = CurrentUnit.parse(this[Keys.currentUnit]),
            todayRangeHours = TodayRange.parse(this[Keys.todayRange]).hours,
            showTempLine = this[Keys.tempLine] ?: d.showTempLine,
            showScreenBand = this[Keys.screenBand] ?: d.showScreenBand,
            dailySummary = this[Keys.dailySummary] ?: d.dailySummary,
            weeklySummary = this[Keys.weeklySummary] ?: d.weeklySummary,
            silentSummaries = this[Keys.silentSummaries] ?: d.silentSummaries,
            historyKeep = HistoryKeep.parse(this[Keys.historyKeep]),
            healthMethodOverride = this[Keys.healthMethod] ?: d.healthMethodOverride,
            watchChargingRotation = this[Keys.watchChargingRotation] ?: d.watchChargingRotation,
            hideDisconnectedOnWidget = this[Keys.hideDisconnectedOnWidget] ?: d.hideDisconnectedOnWidget,
        )
    }
}
