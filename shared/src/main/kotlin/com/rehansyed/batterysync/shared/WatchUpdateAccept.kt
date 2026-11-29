package com.rehansyed.batterysync.shared

/**
 * The channel path the phone opens for a watch update and the watch's accept/reject decision for what arrived.
 *
 * Path: `/bs/update-apk/<code>/<name>[/<length>/<sha256>]`. Length and sha256 (hex) of the APK are
 * announced so the watch can tell a complete file from one still being written by Play services; an older
 * phone omits them (then the watch only checks what it can).
 */
object WatchUpdateAccept {
    const val CHANNEL_PREFIX = "/bs/update-apk/"

    data class Path(val code: Long, val name: String, val length: Long?, val sha256: String?)

    fun path(code: Long, name: String, length: Long, sha256: String) = "$CHANNEL_PREFIX$code/${name.replace('/', '_')}/$length/${sha256.lowercase()}"

    /** Null when [path] is not an update channel path. */
    fun parsePath(path: String): Path? {
        if (!path.startsWith(CHANNEL_PREFIX)) return null
        val parts = path.removePrefix(CHANNEL_PREFIX).split("/")
        val code = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val length = parts.getOrNull(2)?.toLongOrNull()?.takeIf { it > 0 }
        val sha = parts.getOrNull(3)?.takeIf { length != null && it.length == 64 }?.lowercase()
        // An old phone puts the name last and may hold anything after it: keep the first segment.
        return Path(code, parts.getOrNull(1).orEmpty(), length, sha)
    }

    /** What was read from the received file; null when it could not be parsed as an APK. */
    data class Parsed(val packageName: String?, val versionCode: Long, val signers: List<String>)

    data class Input(
        val fileLength: Long,
        val announcedLength: Long?,
        val announcedSha256: String?,
        /** sha256 of the file, computed only when [announcedSha256] is known and the lengths match; else null. */
        val actualSha256: String?,
        val parsed: Parsed?,
        val expectedPackage: String,
        val pathCode: Long,
        val installedCode: Long,
        val installedSigners: List<String>,
    )

    enum class Reason(val log: String, val status: String) {
        EMPTY_FILE("file is empty", "the watch received an empty file"),
        SIZE_MISMATCH("size differs from what the phone announced", "the file arrived incomplete"),
        SHA_MISMATCH("sha256 differs from what the phone announced", "the file arrived damaged"),
        UNPARSEABLE("file is not a readable APK", "the file is not a readable APK"),
        WRONG_PACKAGE("APK is for another package", "the file is another app"),
        WRONG_VERSION("APK version code differs from the announced one", "the file is not the announced version"),
        NOT_NEWER("version is not newer than the installed one", "the watch already has this version"),
        SIGNER_MISMATCH("signed by another key than the installed copy", "signature does not match"),
    }

    sealed interface Verdict {
        data object Accept : Verdict
        data class Reject(val reason: Reason, val detail: String) : Verdict
    }

    fun decide(i: Input): Verdict {
        fun no(r: Reason, d: String) = Verdict.Reject(r, "${r.log} ($d)")
        if (i.fileLength <= 0) return no(Reason.EMPTY_FILE, "0 bytes, announced ${i.announcedLength}")
        if (i.announcedLength != null && i.fileLength != i.announcedLength) return no(Reason.SIZE_MISMATCH, "got ${i.fileLength}, announced ${i.announcedLength}")
        if (i.announcedSha256 != null && !i.announcedSha256.equals(i.actualSha256, ignoreCase = true)) return no(Reason.SHA_MISMATCH, "got ${i.actualSha256}, announced ${i.announcedSha256}")
        val p = i.parsed ?: return no(Reason.UNPARSEABLE, "${i.fileLength} bytes")
        if (p.packageName != i.expectedPackage) return no(Reason.WRONG_PACKAGE, "got ${p.packageName}, expected ${i.expectedPackage}")
        if (p.versionCode != i.pathCode) return no(Reason.WRONG_VERSION, "APK has ${p.versionCode}, announced ${i.pathCode}")
        if (i.pathCode <= i.installedCode) return no(Reason.NOT_NEWER, "update ${i.pathCode}, installed ${i.installedCode}")
        if (!SigningCheck.sameSigner(i.installedSigners, p.signers)) return no(Reason.SIGNER_MISMATCH, "installed ${i.installedSigners}, update ${p.signers}")
        return Verdict.Accept
    }
}
