package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/**
 * Watch → phone on [Protocol.PATH_UPDATE_STATUS] (MessageClient, small UTF-8 JSON): where the watch is with an
 * update the phone sent. An older phone or watch ignores the path (additive).
 *
 * @property stage one of [Stage] as its name; an unknown name decodes to null (ignored).
 * @property code the version code the status is about (0 when unknown).
 * @property name the version name, set with INSTALLED (the version now running).
 * @property reason short sentence fragment with FAILED, e.g. "signature does not match".
 */
@Serializable
data class UpdateStatusMessage(val stage: String, val code: Long = 0, val name: String? = null, val reason: String? = null) {
    enum class Stage { RECEIVED, INSTALLING, INSTALLED, FAILED }

    val parsedStage: Stage? get() = Stage.entries.firstOrNull { it.name == stage }

    companion object {
        fun of(stage: Stage, code: Long, name: String? = null, reason: String? = null) = UpdateStatusMessage(stage.name, code, name, reason)

        fun encode(m: UpdateStatusMessage): ByteArray = Protocol.json.encodeToString(m).encodeToByteArray()

        /** Null for corrupt data or a stage this build does not know. */
        fun decode(bytes: ByteArray): UpdateStatusMessage? =
            runCatching { Protocol.json.decodeFromString<UpdateStatusMessage>(bytes.decodeToString()) }.getOrNull()
                ?.takeIf { it.parsedStage != null }

        /** Short reason for a PackageInstaller status code (the watch's own words, for the phone's banner). */
        fun installFailureReason(status: Int, message: String?): String = when (status) {
            2 -> "install blocked on the watch" // STATUS_FAILURE_BLOCKED
            3 -> "install cancelled on the watch" // STATUS_FAILURE_ABORTED
            4 -> "the watch rejected the file" // STATUS_FAILURE_INVALID
            5 -> "install conflict on the watch" // STATUS_FAILURE_CONFLICT
            6 -> "not enough storage on the watch" // STATUS_FAILURE_STORAGE
            7 -> "not compatible with the watch" // STATUS_FAILURE_INCOMPATIBLE
            else -> "install failed" + (message?.takeIf { it.isNotBlank() }?.let { ": ${it.take(60)}" } ?: "")
        }
    }
}
