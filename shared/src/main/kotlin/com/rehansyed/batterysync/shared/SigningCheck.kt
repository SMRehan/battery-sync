package com.rehansyed.batterysync.shared

/**
 * Compares who signed the installed app with who signed a downloaded update. Android refuses an update
 * signed with another key (and the install would fail only after the download), so the app says so up front.
 */
object SigningCheck {
    /** sha256 of a signing certificate as lower-case hex, no separators. */
    fun digestHex(sha256: ByteArray): String = sha256.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * True when both sides were signed by the same set of certificates (order and letter case ignored).
     * An empty side means the signature could not be read; that is not proof of a mismatch, so this
     * returns true and Android's own installer has the last word.
     */
    fun sameSigner(installed: List<String>, candidate: List<String>): Boolean {
        if (installed.isEmpty() || candidate.isEmpty()) return true
        return installed.map { it.lowercase() }.toSet() == candidate.map { it.lowercase() }.toSet()
    }
}
