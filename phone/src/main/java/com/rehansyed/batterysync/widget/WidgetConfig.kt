package com.rehansyed.batterysync.widget

import android.content.Context
import android.content.SharedPreferences
import com.rehansyed.batterysync.shared.KeyValueWidgetConfig
import com.rehansyed.batterysync.shared.StringKeyValue
import com.rehansyed.batterysync.shared.WidgetConfigStore

/**
 * Per-widget settings (today: how earbuds are drawn), kept in the SharedPreferences file "widget-config"
 * under the AppWidget id and cleared in [BaseWidgetProvider.onDeleted].
 *
 * Deliberately not part of the app's backup: the system assigns new widget ids when widgets are restored,
 * so a restored id could carry another widget's setting. A restored widget starts on the defaults and its
 * settings reopen from the launcher (long-press, then settings).
 */
object WidgetConfig {
    const val PREFS = "widget-config"

    fun of(context: Context): WidgetConfigStore =
        KeyValueWidgetConfig(PrefsKeyValue(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)))

    private class PrefsKeyValue(private val prefs: SharedPreferences) : StringKeyValue {
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(key: String, value: String) = prefs.edit().putString(key, value).apply()
        override fun remove(key: String) = prefs.edit().remove(key).apply()
    }
}
