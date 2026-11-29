package com.rehansyed.batterysync.shared

/** Setting "Live notification (status-bar chip)": when the ongoing notification asks Android 16 to promote it. */
enum class LiveMode {
    /** Never request promotion; always the custom view. */
    OFF,

    /** The standard variant with the chip while charging (the default); the custom view otherwise. */
    CHARGING,

    /** The standard variant with the chip all the time (no custom device table). */
    ALWAYS,
    ;

    companion object {
        /** Stored name back to a mode; anything unknown is the default. */
        fun parse(name: String?): LiveMode = entries.firstOrNull { it.name == name } ?: CHARGING
    }
}

/** What the ongoing notification is built as: the custom view or the standard variant, and whether it asks to be promoted. */
data class NotificationPlan(
    /** Decorated custom view (head row, strip, device table). False = standard title/text/progress variant. */
    val customView: Boolean,
    /** Set EXTRA_REQUEST_PROMOTED_ONGOING. Only ever together with the standard variant. */
    val requestPromoted: Boolean,
)

object LiveNotification {
    /** Live Updates (promoted ongoing notifications) start with this API level. */
    const val MIN_SDK = 36

    /**
     * The decision. Promotion needs a notification without a custom content view (Android 16 rule), so a
     * promoted request and the custom view never go together. Below API 36, or when the user has denied
     * live notifications for the app ([canPostPromoted] false), nothing can be promoted and the custom
     * view (with its device table) is kept. [OFF][LiveMode.OFF] never requests promotion.
     */
    fun plan(mode: LiveMode, charging: Boolean, sdk: Int, canPostPromoted: Boolean): NotificationPlan {
        val custom = NotificationPlan(customView = true, requestPromoted = false)
        if (sdk < MIN_SDK || !canPostPromoted) return custom
        return when (mode) {
            LiveMode.OFF -> custom
            LiveMode.CHARGING -> if (charging) NotificationPlan(customView = false, requestPromoted = true) else custom
            LiveMode.ALWAYS -> NotificationPlan(customView = false, requestPromoted = true)
        }
    }
}
