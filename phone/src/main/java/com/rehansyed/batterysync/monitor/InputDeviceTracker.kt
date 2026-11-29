package com.rehansyed.batterysync.monitor

import android.content.Context
import android.hardware.BatteryState as InputBatteryState
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import kotlin.math.roundToInt

/**
 * Controllers and styluses that report a battery through `InputDevice.getBatteryState()`
 * (API 31+). Listens for devices being added, removed and changed, and polls every 60 s while
 * the service is alive. Devices without a battery are skipped; a removed device is reported
 * as disconnected through [onDisconnected]. The device id is "input:<descriptor>".
 */
class InputDeviceTracker(
    private val context: Context,
    private val onState: (BatteryState) -> Unit,
    private val onDisconnected: (String) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val inputManager: InputManager? = context.getSystemService(InputManager::class.java)
    private val known = mutableMapOf<Int, String>() // input device id → our device id
    private var running = false

    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = poll(deviceId)
        override fun onInputDeviceChanged(deviceId: Int) = poll(deviceId)
        override fun onInputDeviceRemoved(deviceId: Int) {
            known.remove(deviceId)?.let(onDisconnected)
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            pollAll()
            handler.postDelayed(this, POLL_MS)
        }
    }

    fun start() {
        if (Build.VERSION.SDK_INT < 31 || running) return
        val im = inputManager ?: return
        running = true
        im.registerInputDeviceListener(listener, handler)
        ticker.run()
    }

    fun stop() {
        running = false
        handler.removeCallbacks(ticker)
        runCatching { inputManager?.unregisterInputDeviceListener(listener) }
    }

    private fun pollAll() {
        val im = inputManager ?: return
        val ids = im.inputDeviceIds
        ids.forEach(::poll)
        // A device that vanished without a removed callback.
        known.keys.filter { it !in ids }.forEach { gone -> known.remove(gone)?.let(onDisconnected) }
    }

    private fun poll(inputId: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        val device = inputManager?.getInputDevice(inputId) ?: return
        stateFor(device)?.let { state ->
            known[inputId] = state.deviceId
            onState(state)
        }
    }

    private fun stateFor(device: InputDevice): BatteryState? {
        if (Build.VERSION.SDK_INT < 31 || device.isVirtual) return null
        val kind = kindOf(device) ?: return null
        val battery = device.batteryState
        if (!battery.isPresent) return null
        val capacity = battery.capacity
        if (capacity.isNaN() || capacity < 0f) return null
        val charge = when (battery.status) {
            InputBatteryState.STATUS_CHARGING -> ChargeState.CHARGING
            InputBatteryState.STATUS_FULL -> ChargeState.FULL
            InputBatteryState.STATUS_DISCHARGING -> ChargeState.DISCHARGING
            InputBatteryState.STATUS_NOT_CHARGING -> ChargeState.NOT_CHARGING
            else -> ChargeState.UNKNOWN
        }
        return BatteryState(
            deviceId = "input:${device.descriptor}",
            name = device.name,
            kind = kind,
            level = (capacity * 100f).roundToInt().coerceIn(0, 100),
            chargeState = charge,
            connected = true,
            timestampMs = System.currentTimeMillis(),
        )
    }

    /** Stylus and game controller sources only; keyboards, mice and touch panels are left out. */
    private fun kindOf(device: InputDevice): DeviceKind? {
        val s = device.sources
        fun has(mask: Int) = s and mask == mask
        return when {
            has(InputDevice.SOURCE_STYLUS) || "pen" in device.name.lowercase().split(' ', '-', '_') || "stylus" in device.name.lowercase() -> DeviceKind.STYLUS
            has(InputDevice.SOURCE_GAMEPAD) || has(InputDevice.SOURCE_JOYSTICK) -> DeviceKind.CONTROLLER
            else -> null
        }
    }

    companion object {
        private const val POLL_MS = 60_000L
    }
}
