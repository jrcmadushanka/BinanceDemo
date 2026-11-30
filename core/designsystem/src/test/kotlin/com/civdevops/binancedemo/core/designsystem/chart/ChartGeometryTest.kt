package com.civdevops.binancedemo.core.designsystem.chart

import com.civdevops.binancedemo.domain.market.Candle
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.decimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChartGeometryTest {

    private fun candle(openTime: Long, low: String, high: String) = Candle(
        openTime,
        Price.parse(low),
        Price.parse(high),
        Price.parse(low),
        Price.parse(high),
        decimal("1"),
        openTime + 59_999,
        true,
    )

    @Test
    fun theFrame_coversEveryWick_withPadding() {
        val frame = ChartGeometry.frame(listOf(candle(0, "100.00", "110.00"), candle(1, "95.00", "105.00")))!!

        assertEquals(94.25, frame.minPrice, 1e-9)
        assertEquals(110.75, frame.maxPrice, 1e-9)
        assertNull(ChartGeometry.frame(emptyList()))
    }

    @Test
    fun aFlatSeries_stillHasARange() {
        val frame = ChartGeometry.frame(listOf(candle(0, "100.00", "100.00")))!!

        assertEquals(99.5, frame.minPrice, 1e-9)
        assertEquals(100.5, frame.maxPrice, 1e-9)
    }

    @Test
    fun y_mapsTheTopToZero_andTheBottomToTheHeight() {
        val frame = ChartFrame(100.0, 200.0)

        assertEquals(0f, frame.y(200.0, 300f), 1e-4f)
        assertEquals(300f, frame.y(100.0, 300f), 1e-4f)
        assertEquals(150f, frame.y(150.0, 300f), 1e-4f)
    }

    @Test
    fun gridLevels_useNiceSteps_insideTheFrame() {
        assertEquals(
            listOf(65_000.0, 65_200.0, 65_400.0, 65_600.0),
            ChartGeometry.gridLevels(ChartFrame(64_910.0, 65_700.0)),
        )
        assertEquals(listOf(1.0, 1.5, 2.0), ChartGeometry.gridLevels(ChartFrame(0.9, 2.1), target = 3))
    }

    @Test
    fun niceSteps_roundUpTo1_2_or5() {
        assertEquals(1.0, ChartGeometry.niceStep(0.9), 1e-9)
        assertEquals(20.0, ChartGeometry.niceStep(13.0), 1e-9)
        assertEquals(50.0, ChartGeometry.niceStep(31.0), 1e-9)
        assertEquals(100.0, ChartGeometry.niceStep(77.0), 1e-9)
    }

    @Test
    fun timeLabels_areSpreadAcrossTheSeries() {
        assertEquals(listOf(0, 66, 133, 199), ChartGeometry.timeLabelIndexes(200))
        assertEquals(listOf(0, 1), ChartGeometry.timeLabelIndexes(2))
        assertEquals(emptyList<Int>(), ChartGeometry.timeLabelIndexes(0))
    }

    @Test
    fun visible_keepsTheNewest() {
        val candles = (0L until 5L).map { candle(it, "1.00", "2.00") }

        assertEquals(listOf(3L, 4L), ChartGeometry.visible(candles, 2).map { it.openTime })
    }
}
