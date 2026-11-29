package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.WatchUpdateAccept.Reason
import com.rehansyed.batterysync.shared.WatchUpdateAccept.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchUpdateAcceptTest {
    private val sha = "a".repeat(64)
    private fun input(
        fileLength: Long = 5_000,
        announcedLength: Long? = 5_000,
        announcedSha: String? = sha,
        actualSha: String? = sha,
        parsed: WatchUpdateAccept.Parsed? = WatchUpdateAccept.Parsed("pkg", 2001, listOf("aa")),
        installedCode: Long = 1020,
        installedSigners: List<String> = listOf("aa"),
    ) = WatchUpdateAccept.Input(fileLength, announcedLength, announcedSha, actualSha, parsed, "pkg", 2001, installedCode, installedSigners)

    private fun reason(i: WatchUpdateAccept.Input) = (WatchUpdateAccept.decide(i) as Verdict.Reject).reason

    @Test fun acceptsAGoodNewerFile() = assertEquals(Verdict.Accept, WatchUpdateAccept.decide(input()))

    @Test fun acceptsFromAnOldPhoneThatAnnouncedNothing() =
        assertEquals(Verdict.Accept, WatchUpdateAccept.decide(input(announcedLength = null, announcedSha = null, actualSha = null)))

    @Test fun emptyFile() = assertEquals(Reason.EMPTY_FILE, reason(input(fileLength = 0)))

    @Test fun partialFile() = assertEquals(Reason.SIZE_MISMATCH, reason(input(fileLength = 3_000)))

    @Test fun shaMismatch() = assertEquals(Reason.SHA_MISMATCH, reason(input(actualSha = "b".repeat(64))))

    @Test fun shaAnnouncedButNotComputed() = assertEquals(Reason.SHA_MISMATCH, reason(input(actualSha = null)))

    @Test fun unparseable() = assertEquals(Reason.UNPARSEABLE, reason(input(parsed = null)))

    @Test fun wrongPackage() = assertEquals(Reason.WRONG_PACKAGE, reason(input(parsed = WatchUpdateAccept.Parsed("other", 2001, listOf("aa")))))

    @Test fun wrongVersionCode() = assertEquals(Reason.WRONG_VERSION, reason(input(parsed = WatchUpdateAccept.Parsed("pkg", 2000, listOf("aa")))))

    @Test fun notNewer() {
        assertEquals(Reason.NOT_NEWER, reason(input(installedCode = 2001)))
        assertEquals(Reason.NOT_NEWER, reason(input(installedCode = 3000)))
    }

    @Test fun signerMismatch() = assertEquals(Reason.SIGNER_MISMATCH, reason(input(installedSigners = listOf("zz"))))

    @Test fun unreadableSignersDoNotReject() = assertEquals(Verdict.Accept, WatchUpdateAccept.decide(input(installedSigners = emptyList())))

    @Test fun everyReasonHasItsOwnLogAndStatusText() {
        assertEquals(Reason.entries.size, Reason.entries.map { it.log }.toSet().size)
        assertEquals(Reason.entries.size, Reason.entries.map { it.status }.toSet().size)
        assertEquals("signature does not match", Reason.SIGNER_MISMATCH.status)
    }

    @Test fun detailNamesTheNumbers() {
        val d = (WatchUpdateAccept.decide(input(fileLength = 3_000)) as Verdict.Reject).detail
        assertTrue(d.contains("3000") && d.contains("5000"))
    }

    // --- channel path ---

    @Test fun pathRoundTrip() {
        val p = WatchUpdateAccept.path(2001, "0.1.5a", 5_000, sha.uppercase())
        val back = WatchUpdateAccept.parsePath(p)!!
        assertEquals(WatchUpdateAccept.Path(2001, "0.1.5a", 5_000, sha), back)
    }

    @Test fun oldPhonePathHasNoAnnouncement() {
        assertEquals(WatchUpdateAccept.Path(2001, "0.1.5a", null, null), WatchUpdateAccept.parsePath("/bs/update-apk/2001/0.1.5a"))
    }

    @Test fun badPaths() {
        assertNull(WatchUpdateAccept.parsePath("/bs/other/1/x"))
        assertNull(WatchUpdateAccept.parsePath("/bs/update-apk/abc/x"))
        assertNull(WatchUpdateAccept.parsePath("/bs/update-apk/5/x/100/short")?.sha256)
    }

    @Test fun nameWithSlashIsKeptOutOfTheSegments() {
        val back = WatchUpdateAccept.parsePath(WatchUpdateAccept.path(7, "a/b", 10, sha))!!
        assertEquals("a_b", back.name)
        assertEquals(10L, back.length)
    }
}
