package com.civdevops.binancedemo.domain.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoneyTest {

    @Test
    fun usd_isAlwaysTwoDecimals() {
        assertEquals("10.50", Usd.parse("10.5").toPlain())
        assertEquals("0.00", Usd.ZERO.toPlain())
        assertEquals("10000.00", Usd.parse("10000").toPlain())
    }

    @Test(expected = ArithmeticException::class)
    fun usd_rejectsMoreThanTwoDecimals_insteadOfRounding() {
        Usd.parse("1.234")
    }

    @Test
    fun usd_acceptsTrailingZerosBeyondScale() {
        assertEquals("1.20", Usd.parse("1.2000").toPlain())
    }

    @Test
    fun usd_arithmeticAndComparison() {
        val a = Usd.parse("10.25")
        val b = Usd.parse("0.75")
        assertEquals(Usd.parse("11.00"), a + b)
        assertEquals(Usd.parse("9.50"), a - b)
        assertTrue(a > b)
        assertTrue(Usd.parse("1.0") == Usd.parse("1.00"))
        assertTrue(Usd.parse("0.01").isPositive)
        assertFalse(Usd.ZERO.isPositive)
        assertTrue((b - a).isNegative)
        assertFalse(Usd.ZERO.isNegative)
    }

    @Test
    fun btc_isAlwaysEightDecimals() {
        assertEquals("0.00000001", Btc.parse("0.00000001").toPlain())
        assertEquals("1.50000000", Btc.parse("1.5").toPlain())
        assertEquals("0.00000000", Btc.ZERO.toPlain())
        assertEquals(Btc.parse("0.00000001"), Btc.ONE_SATOSHI)
    }

    @Test(expected = ArithmeticException::class)
    fun btc_rejectsMoreThanEightDecimals() {
        Btc.parse("0.000000001")
    }

    @Test
    fun btc_arithmeticAndComparison() {
        val a = Btc.parse("0.5")
        val b = Btc.parse("0.25")
        assertEquals(Btc.parse("0.75"), a + b)
        assertEquals(Btc.parse("0.25"), a - b)
        assertTrue(b < a)
        assertTrue(Btc.ONE_SATOSHI.isPositive)
        assertFalse(Btc.ZERO.isPositive)
        assertTrue((b - a).isNegative)
    }

    @Test
    fun price_isTwoDecimals_andAcceptsBinanceEightDecimalStrings() {
        // Binance sends prices like "65210.45000000", the BTCUSDT tick size is 0.01.
        assertEquals("65210.45", Price.parse("65210.45000000").toPlain())
        assertEquals("65210.40", Price.parse("65210.4").toPlain())
        assertTrue(Price.parse("0.01").isPositive)
        assertFalse(Price.parse("0").isPositive)
        assertTrue(Price.parse("65210.46") > Price.parse("65210.45"))
    }

    @Test(expected = ArithmeticException::class)
    fun price_rejectsSubCentPrecision() {
        Price.parse("65210.455")
    }

    @Test
    fun parseOrNull_returnsNull_forGarbageOrExcessPrecision() {
        assertNull(Usd.parseOrNull("abc"))
        assertNull(Usd.parseOrNull("1.001"))
        assertNull(Btc.parseOrNull("1.000000001"))
        assertNull(Price.parseOrNull(""))
        assertNull(Price.parseOrNull("65210.455"))
        assertNull(Price.parseOrNull("abc"))
        assertNull(Btc.parseOrNull("abc"))
        assertEquals(Price.parse("1.00"), Price.parseOrNull("1"))
        assertEquals(Usd.parse("2.50"), Usd.parseOrNull("2.5"))
        assertEquals(Btc.parse("0.1"), Btc.parseOrNull("0.1"))
    }

    @Test
    fun of_wrapsDecimals_atTheTypeScale() {
        assertEquals("3.00", Usd.of(decimal("3")).toPlain())
        assertEquals("3.00000000", Btc.of(decimal("3")).toPlain())
        assertEquals("3.00", Price.of(decimal("3")).toPlain())
    }
}
