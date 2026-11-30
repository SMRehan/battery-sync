package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.StateBadge

/** The phone drawable of a [StateBadge]; the glyph choice itself is [com.rehansyed.batterysync.shared.StateBadges] (FULL is never the bolt). */
@DrawableRes
fun badgeRes(b: StateBadge): Int = when (b) {
    StateBadge.BOLT -> R.drawable.ic_bs_bolt
    StateBadge.FULL -> R.drawable.ic_bs_full
    StateBadge.LOW -> R.drawable.ic_bs_low
    StateBadge.UNLINKED -> R.drawable.ic_bs_unlinked
    StateBadge.CASE -> R.drawable.ic_bs_case
}
