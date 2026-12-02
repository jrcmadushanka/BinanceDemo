package com.civdevops.binancedemo.domain.money

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * This is the only file in :domain that imports java.math. Everything else goes through [Decimal]
 * and the helpers below, so if we move to Kotlin Multiplatform later only this file needs to
 * change.
 */

/** Just BigDecimal on the JVM. */
typealias Decimal = BigDecimal

/** Decimal places for each kind of value. */
object Scales {
    const val USD = 2
    const val BTC = 8
    const val PRICE = 2
}

/** Parses a plain string like `"65210.45"`. Throws [NumberFormatException] if it isn't a number. */
fun decimal(value: String): Decimal = BigDecimal(value)

fun decimalOrNull(value: String): Decimal? = value.toBigDecimalOrNull()

/** Rounds down. */
fun Decimal.floorTo(scale: Int): Decimal = setScale(scale, RoundingMode.FLOOR)

/** Rounds up. */
fun Decimal.ceilTo(scale: Int): Decimal = setScale(scale, RoundingMode.CEILING)

/**
 * Changes the scale but throws [ArithmeticException] if digits would be lost, so money never gets
 * rounded by accident.
 */
fun Decimal.withScaleExact(scale: Int): Decimal = setScale(scale, RoundingMode.UNNECESSARY)

fun Decimal.divideFloor(divisor: Decimal, scale: Int): Decimal = divide(divisor, scale, RoundingMode.FLOOR)

/** Half-even division. Only for display stuff like percentages, not for money. */
fun Decimal.divideRounded(divisor: Decimal, scale: Int): Decimal = divide(divisor, scale, RoundingMode.HALF_EVEN)

/** Plain string with no exponent. This is what we store and what goes into the MACs. */
fun Decimal.toPlain(): String = toPlainString()

val Decimal.isPositive: Boolean get() = signum() > 0

val Decimal.isNegative: Boolean get() = signum() < 0
