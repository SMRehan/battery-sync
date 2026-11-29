package com.rehansyed.batterysync.ui

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.onboardingDataStore by preferencesDataStore(name = "onboarding")

/** First-run state, kept apart from AppSettings: whether onboarding is done and the usage-access consent. */
class OnboardingStore(private val context: Context) {
    private object Keys {
        val done = booleanPreferencesKey("onboarding_done")
        val usageConsent = booleanPreferencesKey("usage_access_consent")
        val usageConsentMs = longPreferencesKey("usage_access_consent_ms")
    }

    /** null until the store has been read, so the app does not flash the welcome screen. */
    val done: Flow<Boolean> = context.onboardingDataStore.data.map { it[Keys.done] ?: false }

    /** True once the user pressed "Agree and continue" on the usage-access disclosure. */
    val usageConsent: Flow<Boolean> = context.onboardingDataStore.data.map { it[Keys.usageConsent] ?: false }

    suspend fun isDone(): Boolean = done.first()

    suspend fun finish() = context.onboardingDataStore.edit { it[Keys.done] = true }

    /** "Show welcome again" in Settings. Keeps the consent, which is about Android's permission, not this screen. */
    suspend fun showAgain() = context.onboardingDataStore.edit { it[Keys.done] = false }

    suspend fun setUsageConsent(agreed: Boolean, nowMs: Long = System.currentTimeMillis()) {
        context.onboardingDataStore.edit {
            it[Keys.usageConsent] = agreed
            it[Keys.usageConsentMs] = nowMs
        }
    }
}
