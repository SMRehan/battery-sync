package com.rehansyed.batterysync.wear.complication

import android.content.ComponentName
import android.content.Context
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester

/**
 * A face keeps the last SmallImage it was given when a later update has none (Analog M4 kept the green bolt after the phone was
 * unplugged). So when a complication goes from data WITH a SmallImage (charging, critical) to data WITHOUT one (neutral), the gate answers
 * "no data" once, asks for an update right away, and lets the real data through on that next request: the face drops what it cached.
 *
 * The state is tracked per complication instance: whether the last real answer carried a SmallImage, and whether the "no data" is out.
 */
internal object SmallImageGate {
    /** Where the gate keeps its two flags per key. */
    interface Store {
        fun had(key: String): Boolean
        fun setHad(key: String, value: Boolean)
        fun pending(key: String): Boolean
        fun setPending(key: String, value: Boolean)
    }

    /** True when [d] carries a SmallImage the face would cache (the SMALL_IMAGE type always does, and always replaces it). */
    fun carriesSmallImage(d: ComplicationData): Boolean = when (d) {
        is RangedValueComplicationData -> d.smallImage != null
        is ShortTextComplicationData -> d.smallImage != null
        is LongTextComplicationData -> d.smallImage != null
        is SmallImageComplicationData -> true
        else -> false
    }

    /**
     * What to answer for [data] on complication [key]: [NoDataComplicationData] when the face may still hold a SmallImage that [data] does not
     * replace (then [onNoData] is called so the caller asks for the next update), else [data] itself.
     */
    fun answer(store: Store, key: String, data: ComplicationData, onNoData: () -> Unit): ComplicationData {
        val has = carriesSmallImage(data)
        if (store.had(key) && !has && !store.pending(key)) {
            store.setPending(key, true)
            onNoData()
            return NoDataComplicationData()
        }
        store.setPending(key, false)
        store.setHad(key, has)
        return data
    }

    private class PrefsStore(c: Context) : Store {
        private val p = c.getSharedPreferences("small-image-gate", Context.MODE_PRIVATE)
        override fun had(key: String) = p.getBoolean("had:$key", false)
        override fun setHad(key: String, value: Boolean) = p.edit().putBoolean("had:$key", value).apply()
        override fun pending(key: String) = p.getBoolean("pending:$key", false)
        override fun setPending(key: String, value: Boolean) = p.edit().putBoolean("pending:$key", value).apply()
    }

    /** [answer] for a provider [service] answering instance [instanceId]; the next request is asked for when "no data" goes out. */
    fun answer(c: Context, service: Class<*>, instanceId: Int, data: ComplicationData): ComplicationData =
        answer(PrefsStore(c), "${service.simpleName}:$instanceId", data) {
            ComplicationDataSourceUpdateRequester.create(c, ComponentName(c, service)).requestUpdate(instanceId)
        }
}
