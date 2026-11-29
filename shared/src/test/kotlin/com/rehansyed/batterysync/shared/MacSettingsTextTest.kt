package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class MacSettingsTextTest {
    private val now = 1_800_000_000_000L

    @Test fun `no Mac paired offers Add Mac`() {
        assertEquals("Add Mac", MacSettingsText.line(null, 0, now))
        assertEquals("Add Mac", MacSettingsText.line(null, now - 5_000, now))
    }

    @Test fun `paired shows name and age`() {
        assertEquals("MacBook Pro · last sync 4 min ago", MacSettingsText.line("MacBook Pro", now - 4 * 60_000L - 10_000, now))
        assertEquals("MacBook Pro · last sync just now", MacSettingsText.line("MacBook Pro", now - 20_000, now))
        assertEquals("MacBook Pro · last sync 3 h ago", MacSettingsText.line("MacBook Pro", now - 3 * 3_600_000L, now))
        assertEquals("MacBook Pro · last sync 2 d ago", MacSettingsText.line("MacBook Pro", now - 2 * 86_400_000L - 5, now))
    }

    @Test fun `never synced and blank name`() {
        assertEquals("MacBook Pro · not synced yet", MacSettingsText.line("MacBook Pro", 0, now))
        assertEquals("Mac · not synced yet", MacSettingsText.line("  ", 0, now))
    }

    @Test fun `a sync time in the future (clock jitter) reads as just now`() {
        assertEquals("Studio · last sync just now", MacSettingsText.line("Studio", now + 30_000, now))
    }

    @Test fun `forget title names the Mac`() {
        assertEquals("Forget Studio?", MacSettingsText.forgetTitle("Studio"))
        assertEquals("Forget this Mac?", MacSettingsText.forgetTitle(""))
    }
}
