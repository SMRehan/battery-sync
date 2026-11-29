package com.rehansyed.batterysync.update

import android.app.Application
import android.content.Context
import com.rehansyed.batterysync.BuildConfig
import com.rehansyed.batterysync.shared.UpdateRules
import com.rehansyed.batterysync.shared.UpdateStatusText
import com.rehansyed.batterysync.shared.WatchSendFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Play build: no network, no installer and no self-update; the Play Store updates phone and watch. */
object AppUpdates {
    const val SUPPORTED = false
    val release: StateFlow<UpdateRules.Release?> = MutableStateFlow(null)
    val sendStatus: StateFlow<String?> = MutableStateFlow(null)
    val phoneStatus: StateFlow<String?> = MutableStateFlow(null)
    val signingMismatch: StateFlow<Boolean> = MutableStateFlow(false)
    val downloadProgress: StateFlow<Int?> = MutableStateFlow(null)
    val watchFlow: StateFlow<WatchSendFlow.State?> = MutableStateFlow(null)
    val installedCode: Long get() = BuildConfig.VERSION_CODE.toLong()

    /** Same shape as the sideload twin so shared UI code compiles; never filled here. */
    data class WatchInfo(val code: Long?, val name: String?, val installAllowed: Boolean?)

    val watch: StateFlow<WatchInfo?> = MutableStateFlow(null)

    fun init(app: Application) = Unit
    fun onWatchStatus(payload: ByteArray) = Unit
    fun load(c: Context) = Unit
    suspend fun checkIfDue(c: Context, force: Boolean = false): UpdateStatusText.Check? = null
    suspend fun refreshWatch(c: Context) = Unit
    fun openPhoneDownload(c: Context, release: UpdateRules.Release) = Unit
    fun openReleasePage(c: Context, release: UpdateRules.Release) = Unit
    suspend fun installPhone(c: Context, release: UpdateRules.Release) = Unit
    suspend fun sendToWatch(c: Context, release: UpdateRules.Release) = Unit
}
