package com.rehansyed.batterysync.ui

import androidx.annotation.DrawableRes
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.DeviceIcon

/** The drawable of a picked [icon]: `ic_bs_<drawable>`, the house style, one per catalog entry. */
@DrawableRes
fun iconRes(icon: DeviceIcon): Int = when (icon) {
    DeviceIcon.EARBUDS -> R.drawable.ic_bs_buds
    DeviceIcon.HEADPHONES -> R.drawable.ic_bs_headphones
    DeviceIcon.SPEAKER -> R.drawable.ic_bs_speaker
    DeviceIcon.CONTROLLER -> R.drawable.ic_bs_controller
    DeviceIcon.KEYBOARD -> R.drawable.ic_bs_keyboard
    DeviceIcon.MOUSE -> R.drawable.ic_bs_mouse
    DeviceIcon.TRACKPAD -> R.drawable.ic_bs_trackpad
    DeviceIcon.STYLUS -> R.drawable.ic_bs_stylus
    DeviceIcon.PHONE -> R.drawable.ic_bs_phone
    DeviceIcon.TABLET -> R.drawable.ic_bs_tablet
    DeviceIcon.WATCH -> R.drawable.ic_bs_watch
    DeviceIcon.LAPTOP -> R.drawable.ic_bs_laptop
    DeviceIcon.DESKTOP -> R.drawable.ic_bs_desktop
    DeviceIcon.CAR -> R.drawable.ic_bs_car
    DeviceIcon.DOORBELL -> R.drawable.ic_bs_doorbell
    DeviceIcon.CAMERA -> R.drawable.ic_bs_camera
    DeviceIcon.LOCK -> R.drawable.ic_bs_lock
    DeviceIcon.THERMOSTAT -> R.drawable.ic_bs_thermostat
    DeviceIcon.SENSOR -> R.drawable.ic_bs_sensor
    DeviceIcon.LIGHT -> R.drawable.ic_bs_light
    DeviceIcon.HOME -> R.drawable.ic_bs_home
    DeviceIcon.BLUETOOTH -> R.drawable.ic_bs_bluetooth
}

/** The drawable [state] shows when the user picked an icon for it, else null (the caller draws its kind's icon, with the not-connected variants). */
@DrawableRes
fun pickedIconRes(state: BatteryState): Int? = DeviceIcon.overrides(state)?.let(::iconRes)
