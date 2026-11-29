package com.rehansyed.batterysync.wear

import android.app.Application

class WearApp : Application() {
    override fun onCreate() {
        super.onCreate()
        WatchUpdates.init(this)
        WatchWorkers.schedule(this)
        WatchPowerWatcher.register(this)
        // After a crash, update or reboot mid-charge: turn back if the watch is no longer charging.
        ChargingScreenRotation.sync(this)
    }
}
