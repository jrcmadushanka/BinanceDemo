package com.civdevops.binancedemo.core.designsystem.format

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.decimal
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** Spec §10 and §11.1: `$` with the locale's grouping and 2 dp; BTC always 8 dp. */
class MoneyFormatterTest {

    private val us = MoneyFormatter(Locale.US)
    private val de = MoneyFormatter(Locale.GERMANY)
    private val fr = MoneyFormatter(Locale.FRANCE)

    @Test
    fun usd_usesTheLocaleGrouping_andAlwaysShowsCents() {
        assertEquals("$65,210.45", us.usd(Usd.parse("65210.45")))
        assertEquals("$65.210,45", de.usd(Usd.parse("65210.45")))
        assertEquals("$65 210,45", fr.usd(Usd.parse("65210.45")))
        assertEquals("$0.00", us.usd(Usd.ZERO))
        assertEquals("$1,000,000.00", us.usd(Usd.parse("1000000")))
    }

    @Test
    fun negativeAndSignedAmounts() {
        assertEquals("-$200.00", us.usd(Usd.parse("-200")))
        assertEquals("+$200.00", us.signedUsd(Usd.parse("200")))
        assertEquals("-$200.00", us.signedUsd(Usd.parse("-200")))
        assertEquals("$0.00", us.signedUsd(Usd.ZERO))
    }

    @Test
    fun prices_formatLikeUsd() {
        assertEquals("$65,210.45", us.price(Price.parse("65210.45")))
        assertEquals("$65.210,45", de.price(Price.parse("65210.45")))
    }

    @Test
    fun btc_alwaysShowsEightDecimals() {
        assertEquals("0.01533496 BTC", us.btc(Btc.parse("0.01533496")))
        assertEquals("0,50000000 BTC", de.btc(Btc.parse("0.5")))
        assertEquals("1,234.00000000 BTC", us.btc(Btc.parse("1234")))
        assertEquals("0.00000000 BTC", us.btc(Btc.ZERO))
    }

    @Test
    fun percent_isSignedWithTwoDecimals() {
        assertEquals("+2.00%", us.percent(decimal("2")))
        assertEquals("-1.25%", us.percent(decimal("-1.25")))
        assertEquals("0.00%", us.percent(decimal("0")))
        assertEquals("+2,00%", de.percent(decimal("2")))
    }

    @Test
    fun plainNumbers_forInputFields_haveNoGrouping() {
        assertEquals("1234.50", us.plain(Usd.parse("1234.5").value, 2))
        assertEquals("1234,50", de.plain(Usd.parse("1234.5").value, 2))
        assertEquals("0,01533496", de.plain(Btc.parse("0.01533496").value, 8))
    }

    @Test
    fun theDecimalSeparator_followsTheLocale() {
        assertEquals('.', us.decimalSeparator)
        assertEquals(',', de.decimalSeparator)
        assertEquals(',', fr.decimalSeparator)
    }
}
