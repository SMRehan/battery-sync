package com.rehansyed.batterysync.wear

import android.app.Application
import android.content.Context
import com.google.android.gms.wearable.ChannelClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Play build: updates come from the Play Store, so the watch never installs APKs itself. */
object WatchUpdates {
    const val CHANNEL_PREFIX = "/bs/update-apk/"
    const val SUPPORTED = false

    data class Staged(val code: Long, val name: String)

    val staged: StateFlow<Staged?> = MutableStateFlow(null)

    val signingMismatch: StateFlow<Boolean> = MutableStateFlow(false)

    fun init(app: Application) = Unit

    fun installAllowed(c: Context): Boolean? = null

    fun load(c: Context) = Unit

    fun reportInstalledIfPending(c: Context) = Unit

    fun receive(c: Context, channel: ChannelClient.Channel) = Unit

    fun onInputClosed(c: Context, channel: ChannelClient.Channel, closeReason: Int, errorCode: Int) = Unit

    fun allowed(c: Context): Boolean = false

    fun installStaged(c: Context): Boolean = false
}
