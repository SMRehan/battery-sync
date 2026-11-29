package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SigningCheckTest {
    @Test fun sameDigestsMatch() = assertTrue(SigningCheck.sameSigner(listOf("aa11"), listOf("aa11")))
    @Test fun orderAndCaseIgnored() = assertTrue(SigningCheck.sameSigner(listOf("AA11", "bb22"), listOf("bb22", "aa11")))
    @Test fun differentDigestsMismatch() = assertFalse(SigningCheck.sameSigner(listOf("aa11"), listOf("cc33")))
    @Test fun extraSignerMismatch() = assertFalse(SigningCheck.sameSigner(listOf("aa11"), listOf("aa11", "bb22")))
    @Test fun unreadableSideIsNotAMismatch() {
        assertTrue(SigningCheck.sameSigner(emptyList(), listOf("aa11")))
        assertTrue(SigningCheck.sameSigner(listOf("aa11"), emptyList()))
    }
    @Test fun digestHexIsLowerCasePadded() =
        assertEquals("000fff", SigningCheck.digestHex(byteArrayOf(0, 0x0f, 0xff.toByte())))
}
