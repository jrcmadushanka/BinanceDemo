package com.civdevops.binancedemo.core.designsystem.format

import com.civdevops.binancedemo.domain.money.Btc
import com.civdevops.binancedemo.domain.money.Decimal
import com.civdevops.binancedemo.domain.money.Price
import com.civdevops.binancedemo.domain.money.Usd
import com.civdevops.binancedemo.domain.money.isNegative
import com.civdevops.binancedemo.domain.money.isPositive
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * The one formatter for money on screen (spec §10): `$` with the locale's grouping and 2 dp, BTC
 * always with 8 dp, signed percentages. Values arrive at their fixed scale, so nothing is rounded here.
 * The quote currency is always shown as USD (spec A1).
 */
class MoneyFormatter(locale: Locale) {

    private val symbols = DecimalFormatSymbols.getInstance(locale)

    val decimalSeparator: Char = symbols.decimalSeparator

    private val twoDecimals = format("#,##0.00")
    private val eightDecimals = format("#,##0.00000000")

    fun usd(amount: Usd): String = money(amount.value)

    fun price(price: Price): String = money(price.value)

    /** "+$200.00" for gains, "-$200.00" for losses, "$0.00" when flat. */
    fun signedUsd(amount: Usd): String = (if (amount.isPositive) "+" else "") + money(amount.value)

    fun btc(amount: Btc): String = "${eightDecimals.format(amount.value)} $BTC"

    fun percent(value: Decimal): String {
        val sign = if (value.isPositive) "+" else ""
        return "$sign${twoDecimals.format(value)}%"
    }

    /** A value for an editable field: no grouping, the locale's decimal separator, [decimals] places. */
    fun plain(value: Decimal, decimals: Int): String {
        val pattern = if (decimals == 0) "0" else "0." + "0".repeat(decimals)
        return format(pattern).format(value)
    }

    private fun money(value: Decimal): String {
        val digits = twoDecimals.format(value.abs())
        return if (value.isNegative) "-$$digits" else "$$digits"
    }

    private fun format(pattern: String) = DecimalFormat(pattern, symbols).apply {
        // Inputs are already at their scale; DOWN only guards against a caller passing more digits.
        roundingMode = RoundingMode.DOWN
        isGroupingUsed = pattern.contains(',')
    }

    private companion object {
        const val BTC = "BTC"
    }
}
