package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one resizable widget: what it draws at each size it can be dragged to, and the hide-disconnected setting. */
class WidgetBucketsTest {
    private val now = 10_000_000L
    private val low = DisplayRules.DEFAULT_LOW_LEVEL

    private fun dev(id: String, level: Int, kind: DeviceKind = DeviceKind.CONTROLLER, connected: Boolean = true) = BatteryState(
        deviceId = id, name = id, kind = kind, level = level, chargeState = ChargeState.DISCHARGING,
        connected = connected, timestampMs = if (connected) now else now - 3 * 3_600_000L,
    )

    private val phone = dev("phone", 80, DeviceKind.PHONE)

    private fun at(c: Int, r: Int) = WidgetBuckets.of(WidgetBuckets.widthOf(c), WidgetBuckets.heightOf(r))

    @Test fun launcherCellsToBuckets() {
        assertEquals(WidgetSizeClass.ONE, at(1, 1).size)
        assertEquals(WidgetSizeClass.SMALL, at(2, 1).size)
        assertEquals(WidgetSizeClass.ROW, at(3, 1).size)
        assertEquals(WidgetSizeClass.ROW, at(4, 1).size)
        assertEquals(WidgetSizeClass.ROW, at(5, 1).size)
        assertEquals(WidgetSizeClass.GRID, at(2, 2).size)
        assertEquals(WidgetSizeClass.TALL, at(2, 3).size)
        assertEquals(WidgetSizeClass.HERO, at(4, 2).size)
        assertEquals(WidgetSizeClass.WIDE, at(4, 3).size)
        assertEquals(WidgetSizeClass.WIDE, at(4, 6).size)
        assertEquals(WidgetSizeClass.ONE, at(1, 3).size)
        assertEquals(WidgetSizeClass.TALL, at(2, 6).size)
    }

    @Test fun rowSlotsFollowWidth() {
        assertEquals(4, at(3, 1).rowSlots)
        assertEquals(5, at(4, 1).rowSlots)
        assertEquals(5, WidgetBuckets.of(900, 84).rowSlots)
    }

    @Test fun biggerWidgetsHoldMore() {
        val small = at(2, 3).geometry.capacity
        val big = at(2, 7).geometry.capacity
        assertTrue(big > small)
        val wide = at(4, 3).geometry
        assertEquals(2, wide.columns)
        assertTrue(at(4, 7).geometry.capacity > wide.capacity)
        assertTrue(WidgetBuckets.of(2000, 3000).geometry.capacity <= WidgetBuckets.MAX_CELLS)
    }

    @Test fun planUsesTheBucketGrid() {
        val devices = listOf(phone) + (1..9).map { dev("d$it", 10 + it) }
        val b = at(4, 7)
        val plan = WidgetSlots.plan(devices, now, low, b.size, grid = b.geometry)
        assertEquals(10, plan.cells.size)
        assertTrue(plan.cells.none { it is WidgetCell.More })
        val tiny = at(4, 2)
        assertTrue(WidgetSlots.plan(devices, now, low, tiny.size, grid = tiny.geometry).cells.any { it is WidgetCell.More })
    }

    @Test fun hideDisconnectedLeavesAwayDevicesOut() {
        val devices = listOf(phone, dev("watch", 70, DeviceKind.WATCH), dev("hp", 50, DeviceKind.HEADPHONES, connected = false))
        val b = at(4, 3)
        fun ids(hide: Boolean) = WidgetSlots.plan(devices, now, low, b.size, grid = b.geometry, hideAway = hide)
            .cells.mapNotNull { (it as? WidgetCell.Single)?.row?.deviceId }.toSet()
        assertEquals(setOf("phone", "watch", "hp"), ids(false))
        assertEquals(setOf("phone", "watch"), ids(true))
    }

    @Test fun hideDisconnectedKeepsThePhoneWhenNothingElseIsConnected() {
        val devices = listOf(phone, dev("hp", 50, DeviceKind.HEADPHONES, connected = false))
        val b = at(4, 3)
        val plan = WidgetSlots.plan(devices, now, low, b.size, grid = b.geometry, hideAway = true)
        assertFalse(plan.isEmpty)
        assertEquals(listOf("phone"), plan.cells.map { (it as WidgetCell.Single).row.deviceId })
    }
}
