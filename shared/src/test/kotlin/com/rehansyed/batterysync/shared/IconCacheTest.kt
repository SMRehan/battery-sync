package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconCacheTest {
    private val now = 1_000_000L

    @Test fun namingAndParsing() {
        assertEquals("com.a.b-42.png", IconCache.fileName("com.a.b", 42))
        assertEquals("com.a.b@42", IconCache.entryOf("com.a.b-42.png"))
        assertEquals("com.a.b", IconCache.pkgOf("com.a.b-42.png"))
        assertNull(IconCache.entryOf("notes.txt"))
        assertNull(IconCache.entryOf("com.a.b-x.png"))
        assertEquals("icon:com.a.b@7", IconCache.dataKey("com.a.b", 7))
        assertEquals("com.a.b" to 7L, IconCache.parseDataKey("icon:com.a.b@7"))
        assertNull(IconCache.parseDataKey("payload"))
        assertNull(IconCache.parseEntry("com.a.b@x"))
    }

    @Test fun newAppIsMissing() {
        assertEquals(listOf("b@1"), IconCache.missing(listOf("a@1", "b@1"), setOf("a@1"), emptyMap(), now))
    }

    @Test fun updatedAppIsMissingAgain() {
        assertEquals(listOf("a@2"), IconCache.missing(listOf("a@2"), setOf("a@1"), emptyMap(), now))
    }

    @Test fun nothingMissingMeansNoRequest() {
        assertEquals(emptyList<String>(), IconCache.missing(listOf("a@1", "b@1"), setOf("a@1", "b@1"), emptyMap(), now))
        assertEquals(emptyList<String>(), IconCache.missing(emptyList(), emptySet(), emptyMap(), now))
    }

    @Test fun alreadyAskedRecentlyIsNotAskedAgain() {
        val asked = mapOf("a@1" to now - 30_000)
        assertEquals(emptyList<String>(), IconCache.missing(listOf("a@1"), emptySet(), asked, now))
        // After the re-ask window it is asked again.
        assertEquals(listOf("a@1"), IconCache.missing(listOf("a@1"), emptySet(), asked, now + IconCache.REASK_MS))
    }

    @Test fun capsAndDedupes() {
        val reported = (1..30).map { "p$it@1" } + "p1@1"
        assertEquals(20, IconCache.missing(reported, emptySet(), emptyMap(), now).size)
        assertEquals(listOf("a@1"), IconCache.missing(listOf("a@1", "a@1", "bad"), emptySet(), emptyMap(), now))
    }

    @Test fun staleDropsOtherPackagesAndOldVersions() {
        val existing = listOf("a-1.png", "a-2.png", "b-1.png", "c-3.png", "junk.txt")
        assertEquals(listOf("a-1.png", "c-3.png", "junk.txt"), IconCache.stale(existing, setOf("a", "b")))
    }

    @Test fun staleCapsTotal() {
        val existing = (1..5).map { "p$it-$it.png" }
        assertEquals(listOf("p1-1.png", "p2-2.png"), IconCache.stale(existing, existing.map { IconCache.pkgOf(it)!! }.toSet(), max = 3))
    }

    @Test fun chooseFallbackOrder() {
        assertEquals(IconSource.WATCH_FILE, IconSource.choose(hasWatchFile = true, installedOnPhone = true))
        assertEquals(IconSource.WATCH_FILE, IconSource.choose(true, false))
        assertEquals(IconSource.PHONE_APP, IconSource.choose(false, true))
        assertEquals(IconSource.GENERIC, IconSource.choose(false, false))
    }
}
