package com.rehansyed.batterysync.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.rehansyed.batterysync.shared.TipTarget
import com.rehansyed.batterysync.shared.TipTargets
import com.rehansyed.batterysync.shared.Tips

/** Opens the settings page that fits a tip. The choice is [TipTargets]; this resolves the intents. */
object TipActions {
    private const val ACTION_CHARGING_OPTIMIZATION = "com.android.settings.action.CHARGING_OPTIMIZATION"

    private fun intentFor(context: Context, target: TipTarget): Intent = when (target) {
        TipTarget.CHARGING -> Intent(ACTION_CHARGING_OPTIMIZATION)
        TipTarget.BATTERY_SAVER -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
        TipTarget.APP -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun resolves(context: Context, target: TipTarget): Boolean =
        intentFor(context, target).resolveActivity(context.packageManager) != null

    /** The page that will open for a tip titled [tipTitle], for the button label. */
    fun targetFor(context: Context, tipTitle: String): TipTarget =
        TipTargets.choose(Tips.keyForTitle(tipTitle)) { resolves(context, it) }

    /** Opens [target]; falls back to app settings if it cannot start. */
    fun open(context: Context, target: TipTarget) {
        runCatching { context.startActivity(intentFor(context, target)) }.onFailure {
            if (target != TipTarget.APP) runCatching { context.startActivity(intentFor(context, TipTarget.APP)) }
        }
    }
}
