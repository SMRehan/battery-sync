package com.rehansyed.batterysync.shared

/** Sentences for the on-demand update check (Settings › Check now) and the watch row of the update card. */
object UpdateStatusText {
    /** What one GitHub check produced: a parsed [release] (null if none) or an [error] reason. */
    data class Check(val release: UpdateRules.Release?, val checkedAtMs: Long, val error: String? = null, val noRelease: Boolean = false)

    /** What the user is told. */
    sealed interface Result {
        data class UpToDate(val checkedAtMs: Long) : Result
        data class Available(val versionName: String) : Result
        data class Failed(val reason: String) : Result
        /** GitHub answered 404: nothing has been published yet. Not an error. */
        data object NoRelease : Result
    }

    /**
     * Turns a [Check] into a [Result]; "available" when the phone or a known watch is behind, or when
     * [extraBehind] (a watch that is away and may be behind, see [UpdateActionsModel]) says so.
     */
    fun result(check: Check, installedCode: Long, watchKnown: Boolean, watchCode: Long?, extraBehind: Boolean = false): Result {
        check.error?.let { return Result.Failed(it) }
        if (check.noRelease) return Result.NoRelease
        val release = check.release ?: return Result.Failed("unexpected reply from GitHub")
        val behind = UpdateRules.offerPhone(release, installedCode) || UpdateRules.offerWatch(release, watchKnown, watchCode) || extraBehind
        return if (behind) Result.Available(release.versionName) else Result.UpToDate(check.checkedAtMs)
    }

    /** "Up to date · checked 09:12", "Version 0.1.1 available" or "Couldn't check: no connection". */
    fun line(result: Result, formatTime: (Long) -> String): String = when (result) {
        is Result.UpToDate -> "Up to date · checked ${formatTime(result.checkedAtMs)}"
        is Result.Available -> "Version ${result.versionName} available"
        is Result.Failed -> "Couldn't check: ${result.reason}"
        Result.NoRelease -> "No release published yet"
    }

    /** Plain reason for an HTTP error from the GitHub API. */
    fun httpReason(code: Int): String = when (code) {
        404 -> "no release published yet"
        403, 429 -> "GitHub is limiting requests, try again later"
        in 500..599 -> "GitHub is having problems"
        else -> "GitHub answered $code"
    }

    /** Label of the update card's watch row; a watch that never reported a version is "unknown". */
    fun watchLabel(watchVersionName: String?, watchCode: Long?): String = when {
        watchCode == null && watchVersionName == null -> "Watch version unknown"
        else -> "Watch app · watch has ${watchVersionName ?: "build $watchCode"}"
    }
}
