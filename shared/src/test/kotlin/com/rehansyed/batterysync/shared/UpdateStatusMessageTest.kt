package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.UpdateStatusMessage.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateStatusMessageTest {
    @Test fun pathIsStable() = assertEquals("/bs/update-status", Protocol.PATH_UPDATE_STATUS)

    @Test fun roundTripsEveryStage() {
        for (s in Stage.entries) {
            val m = UpdateStatusMessage.of(s, 1041, "0.1.6", if (s == Stage.FAILED) "signature does not match" else null)
            val back = UpdateStatusMessage.decode(UpdateStatusMessage.encode(m))!!
            assertEquals(m, back)
            assertEquals(s, back.parsedStage)
        }
    }

    @Test fun payloadIsSmallJson() {
        val bytes = UpdateStatusMessage.encode(UpdateStatusMessage.of(Stage.INSTALLED, 2001, "0.1.6"))
        assertTrue(bytes.size < 120)
        assertTrue(bytes.decodeToString().startsWith("{"))
    }

    @Test fun unknownStageAndCorruptDataAreIgnored() {
        assertNull(UpdateStatusMessage.decode("""{"stage":"REBOOTING","code":1}""".encodeToByteArray()))
        assertNull(UpdateStatusMessage.decode("not json".encodeToByteArray()))
        assertNull(UpdateStatusMessage.decode(ByteArray(0)))
    }

    @Test fun unknownKeysAreIgnored() {
        val m = UpdateStatusMessage.decode("""{"stage":"RECEIVED","code":7,"future":true}""".encodeToByteArray())!!
        assertEquals(Stage.RECEIVED, m.parsedStage)
        assertEquals(7L, m.code)
    }

    @Test fun installFailureReasons() {
        assertEquals("install blocked on the watch", UpdateStatusMessage.installFailureReason(2, null))
        assertEquals("not enough storage on the watch", UpdateStatusMessage.installFailureReason(6, "x"))
        assertEquals("install failed: boom", UpdateStatusMessage.installFailureReason(1, "boom"))
        assertEquals("install failed", UpdateStatusMessage.installFailureReason(1, null))
    }
}
