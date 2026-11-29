package com.rehansyed.batterysync.monitor

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.notifStore by preferencesDataStore(name = "notification")

/** State of the ongoing notification kept apart from [com.rehansyed.batterysync.data.AppSettings]. */
class NotificationPrefs(private val context: Context) {
    private val hideUntilKey = longPreferencesKey("hide_until_ms")

    /** Epoch ms until which the ongoing notification shows its minimal form; 0 = not hidden. */
    val hideUntilMs: Flow<Long> = context.notifStore.data.map { it[hideUntilKey] ?: 0L }

    suspend fun hideUntil(): Long = hideUntilMs.first()

    suspend fun setHideUntil(ms: Long) {
        context.notifStore.edit { it[hideUntilKey] = ms }
    }

    companion object {
        const val HIDE_FOR_MS = 3_600_000L
    }
}
