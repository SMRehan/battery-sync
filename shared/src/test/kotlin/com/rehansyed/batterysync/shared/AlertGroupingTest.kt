package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class AlertGroupingTest {
    private fun a(type: String, title: String, t: Long, text: String = "") = AlertLine(type, title, text, t)

    @Test fun repeatsCollapseToNewestWithCount() {
        val g = AlertGrouping.collapse(listOf(a("alarm", "Charged to 80%", 100, "old"), a("alarm", "Charged to 80%", 300, "new"), a("alarm", "Charged to 80%", 200)))
        assertEquals(1, g.size)
        assertEquals(3, g[0].count)
        assertEquals(300L, g[0].timeMs)
        assertEquals("new", g[0].text)
    }

    @Test fun sameTitleDifferentTypeStaysSeparate() {
        val g = AlertGrouping.collapse(listOf(a("low", "X", 2), a("heat", "X", 1)))
        assertEquals(2, g.size)
    }

    @Test fun resultIsNewestFirstAndKeepsTotal() {
        val g = AlertGrouping.collapse(listOf(a("low", "B", 10), a("alarm", "A", 50), a("low", "B", 5), a("heat", "C", 30)))
        assertEquals(listOf("A", "C", "B"), g.map { it.title })
        assertEquals(4, AlertGrouping.total(g))
    }

    @Test fun emptyInput() = assertEquals(emptyList<AlertGroup>(), AlertGrouping.collapse(emptyList()))
}
