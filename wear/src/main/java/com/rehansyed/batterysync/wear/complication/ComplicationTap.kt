package com.rehansyed.batterysync.wear.complication

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.wear.watchface.complications.data.ComplicationType
import com.rehansyed.batterysync.wear.MainActivity

/**
 * Which complication built the data. Each source owns a block of request codes (one per [ComplicationType]), so no two
 * complications share a PendingIntent and the codes stay clear of the app's other ones (find watch uses 0 and 1).
 */
internal enum class ComplicationSource(private val requestBase: Int) {
    PHONE(1_100),
    WATCH(1_200),
    COMBINED(1_300),
    LOWEST(1_400),
    RING(1_500),
    ;

    fun requestCode(type: ComplicationType): Int = requestBase + type.ordinal
}

/** Tapping any battery-sync complication opens the watch app, the same way its launcher icon does. */
internal object ComplicationTap {
    /** The launcher's intent for the watch app: MAIN + LAUNCHER on [MainActivity], in its own task. */
    fun launchIntent(c: Context): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setClass(c, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun openApp(c: Context, source: ComplicationSource, type: ComplicationType): PendingIntent = PendingIntent.getActivity(
        c, source.requestCode(type), launchIntent(c), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
