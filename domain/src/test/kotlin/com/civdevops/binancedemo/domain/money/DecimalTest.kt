package com.civdevops.binancedemo.domain.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecimalTest {

    @Test
    fun floorTo_roundsDown_forPositiveValues() {
        assertEquals("1.23", decimal("1.239").floorTo(Scales.USD).toPlain())
    }

    @Test
    fun ceilTo_roundsUp_forPositiveValues() {
        assertEquals("1.24", decimal("1.231").ceilTo(Scales.USD).toPlain())
    }

    @Test
    fun rounding_keepsExactValues_unchanged() {
        assertEquals("1.20", decimal("1.2").floorTo(Scales.USD).toPlain())
        assertEquals("1.20", decimal("1.2").ceilTo(Scales.USD).toPlain())
    }

    @Test
    fun divideFloor_matchesBuyQuantityExample() {
        // qty = floor(spend / price, 8), then cost = ceil(qty × price, 2) must not be more than
        // spend.
        val price = decimal("65210.45")
        val qty = decimal("1000").divideFloor(price, Scales.BTC)
        assertEquals("0.01533496", qty.toPlain())
        assertEquals("1000.00", qty.multiply(price).ceilTo(Scales.USD).toPlain())
    }

    @Test
    fun toPlain_neverUsesExponentNotation() {
        assertEquals("100000", decimal("1E+5").toPlain())
        assertEquals("0.00000001", decimal("1E-8").toPlain())
    }

    @Test
    fun decimalOrNull_returnsNull_forNonNumbers() {
        assertNull(decimalOrNull("abc"))
        assertNull(decimalOrNull(""))
        assertEquals(decimal("12.5"), decimalOrNull("12.5"))
    }

    @Test(expected = NumberFormatException::class)
    fun decimal_throws_forNonNumbers() {
        decimal("not a number")
    }

    @Test
    fun isPositive_isStrict() {
        assertTrue(decimal("0.00000001").isPositive)
        assertFalse(decimal("0").isPositive)
        assertFalse(decimal("-1").isPositive)
    }
}
