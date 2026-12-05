package com.rehansyed.batterysync.widget

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.DisplayRules.Family

/**
 * Battery colour roles for widgets (DESIGN.md "Battery families"). The fill and track live in
 * drawables, so they follow the wallpaper on their own. Text and icon colours cannot be resource
 * references in RemoteViews, so they are resolved here for both light and dark and sent together
 * (API 34+) or for the current mode (older).
 */
internal class WidgetPalette(private val ctx: Context) {
    private val light = ctx.withNight(false)
    private val dark = ctx.withNight(true)

    val isNight: Boolean =
        ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    class Role(@ColorInt val light: Int, @ColorInt val dark: Int)

    class Roles(val content: Role, val statusBg: Role, val statusGlyph: Role)

    private fun role(@ColorRes id: Int) = Role(light.getColor(id), dark.getColor(id))

    fun roles(family: Family): Roles = when (family) {
        Family.SELF -> Roles(role(R.color.widget_self_on), role(R.color.widget_self_sbg), role(R.color.widget_self_sglyph))
        Family.DIRECT -> Roles(role(R.color.widget_direct_on), role(R.color.widget_direct_sbg), role(R.color.widget_direct_sglyph))
        Family.RELAYED -> Roles(role(R.color.widget_relayed_on), role(R.color.widget_relayed_sbg), role(R.color.widget_relayed_sglyph))
        Family.LOW -> Roles(role(R.color.widget_low_on), role(R.color.widget_low_sbg), role(R.color.widget_low_sglyph))
        Family.STALE -> Roles(role(R.color.widget_stale_on), role(R.color.widget_stale_sbg), role(R.color.widget_stale_sglyph))
    }

    val onBackground: Role get() = role(R.color.widget_on_bg)

    /** Applies [role] through a remotable int setter, with both modes when the platform supports it. */
    fun set(rv: RemoteViews, viewId: Int, method: String, role: Role) {
        if (Build.VERSION.SDK_INT >= 34) rv.setColorInt(viewId, method, role.light, role.dark)
        else rv.setInt(viewId, method, if (isNight) role.dark else role.light)
    }
}

private fun Context.withNight(night: Boolean): Context {
    val cfg = Configuration(resources.configuration)
    val mode = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
    return createConfigurationContext(cfg)
}
