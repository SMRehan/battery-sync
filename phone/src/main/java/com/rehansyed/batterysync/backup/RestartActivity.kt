package com.rehansyed.batterysync.backup

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process

/**
 * Restarts the app process after a restore (so no cached SharedPreferences, DataStore or Room instance
 * keeps old data). Runs in its own process (":restart"): it kills the main process, starts the launcher
 * activity in a fresh task, and exits. Shows nothing.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pid = intent.getIntExtra(EXTRA_PID, -1)
        @Suppress("DEPRECATION")
        val next = intent.getParcelableExtra<Intent>(EXTRA_NEXT)
        if (pid > 0) Process.killProcess(pid)
        if (next != null) startActivity(next)
        finish()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"
        private const val EXTRA_NEXT = "next"

        /** Call while the app is in front: hands over to the restart process, which kills this one. */
        fun restart(context: Context) {
            val app = context.applicationContext
            val launch = app.packageManager.getLaunchIntentForPackage(app.packageName) ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            app.startActivity(
                Intent(app, RestartActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(EXTRA_PID, Process.myPid())
                    .putExtra(EXTRA_NEXT, launch),
            )
        }
    }
}
