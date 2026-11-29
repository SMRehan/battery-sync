package com.rehansyed.batterysync.shared

/** How a widget draws earbuds: one box per device, or one box per reporting part. */
enum class EarbudsMode(val key: String) {
    /** One box per earbuds device (the lower bud, as before). The default. */
    COMBINED("combined"),

    /** Left, Case, Right: one box per part that is reporting; parts not reporting are left out. */
    SPLIT("split");

    companion object {
        /** The mode stored under [key]; anything unknown (or null) is [COMBINED]. */
        fun parse(key: String?): EarbudsMode = entries.firstOrNull { it.key == key } ?: COMBINED
    }
}

/** Per-widget settings, keyed by the AppWidget id. */
interface WidgetConfigStore {
    /** The earbuds mode of widget [appWidgetId]; [EarbudsMode.COMBINED] until one is set. */
    fun earbudsMode(appWidgetId: Int): EarbudsMode

    fun setEarbudsMode(appWidgetId: Int, mode: EarbudsMode)

    /** Forgets every setting of [appWidgetId] (the widget was removed). */
    fun clear(appWidgetId: Int)
}

/** The minimal string store a [WidgetConfigStore] needs; the phone backs it with SharedPreferences. */
interface StringKeyValue {
    fun get(key: String): String?
    fun put(key: String, value: String)
    fun remove(key: String)
}

/** [WidgetConfigStore] over any [StringKeyValue]: one key per setting per widget id. */
class KeyValueWidgetConfig(private val kv: StringKeyValue) : WidgetConfigStore {
    private fun earbudsKey(id: Int) = "earbuds_$id"

    override fun earbudsMode(appWidgetId: Int): EarbudsMode = EarbudsMode.parse(kv.get(earbudsKey(appWidgetId)))

    override fun setEarbudsMode(appWidgetId: Int, mode: EarbudsMode) {
        // The default is stored as no key at all, so an untouched widget leaves nothing behind.
        if (mode == EarbudsMode.COMBINED) kv.remove(earbudsKey(appWidgetId)) else kv.put(earbudsKey(appWidgetId), mode.key)
    }

    override fun clear(appWidgetId: Int) = kv.remove(earbudsKey(appWidgetId))
}
