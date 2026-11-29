package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryExportTest {
    @Test fun escaping() {
        assertEquals("plain", HistoryExport.field("plain"))
        assertEquals("\"a,b\"", HistoryExport.field("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", HistoryExport.field("say \"hi\""))
        assertEquals("\"l1\nl2\"", HistoryExport.field("l1\nl2"))
    }

    @Test fun file() {
        val r = ExportReading("phone", 1_000_000, 82, "CHARGING", 1612, 4200, 31.44f, true, "OWN")
        val r2 = ExportReading("pixel,buds", 2_000_000, 50, "DISCHARGING", null, null, null, null, "BLUETOOTH")
        val s = ExportSession("phone", "CHARGE_COUNTER", 0, 3_600_000, 20, 80, 2999.96)
        val csv = HistoryExport.text(listOf(r, r2), listOf(s))
        val lines = csv.split("\r\n")
        assertEquals("# readings", lines[0])
        assertEquals(HistoryExport.READINGS_HEADER, lines[1])
        assertEquals("phone,1970-01-01T00:16:40Z,1000000,82,CHARGING,1612,4200,31.4,true,OWN", lines[2])
        assertEquals("\"pixel,buds\",1970-01-01T00:33:20Z,2000000,50,DISCHARGING,,,,,BLUETOOTH", lines[3])
        assertEquals("", lines[4])
        assertEquals("# charge sessions", lines[5])
        assertEquals(HistoryExport.SESSIONS_HEADER, lines[6])
        assertEquals("phone,CHARGE_COUNTER,1970-01-01T00:00:00Z,1970-01-01T01:00:00Z,0,3600000,20,80,3000.0", lines[7])
    }

    @Test fun keepAndRange() {
        assertEquals(365, HistoryKeep.parse(null).days)
        assertEquals(null, HistoryKeep.parse("FOREVER").days)
        assertEquals(72, TodayRange.parse(72).hours)
        assertEquals(24, TodayRange.parse(5).hours)
    }
}
