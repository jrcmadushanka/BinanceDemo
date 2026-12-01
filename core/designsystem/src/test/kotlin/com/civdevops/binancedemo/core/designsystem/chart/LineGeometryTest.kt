package com.civdevops.binancedemo.core.designsystem.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LineGeometryTest {

    private val points = listOf(LinePoint(0, 100.0), LinePoint(10, 200.0), LinePoint(100, 150.0))
    private val geometry = LineGeometry(points)

    @Test
    fun `x follows time, not index`() {
        assertEquals(0f, geometry.x(0, 1000f), 0.01f)
        assertEquals(100f, geometry.x(1, 1000f), 0.01f)
        assertEquals(1000f, geometry.x(2, 1000f), 0.01f)
    }

    @Test
    fun `higher values are higher on screen and stay inside the plot`() {
        val low = geometry.y(0, 100f)
        val high = geometry.y(1, 100f)
        assertTrue(high < low)
        assertTrue(high > 0f && low < 100f)
    }

    @Test
    fun `a flat line is drawn in the middle`() {
        val flat = LineGeometry(listOf(LinePoint(0, 10_000.0), LinePoint(5, 10_000.0)))
        assertEquals(50f, flat.y(0, 100f), 0.01f)
    }

    @Test
    fun `scrubbing picks the nearest point`() {
        assertEquals(0, geometry.nearestIndex(40f, 1000f))
        assertEquals(1, geometry.nearestIndex(60f, 1000f))
        assertEquals(2, geometry.nearestIndex(990f, 1000f))
        assertNull(LineGeometry(emptyList()).nearestIndex(10f, 1000f))
    }
}
