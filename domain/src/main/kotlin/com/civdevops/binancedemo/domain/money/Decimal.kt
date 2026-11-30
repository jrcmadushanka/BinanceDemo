package com.civdevops.binancedemo.domain.money

import java.math.BigDecimal
import java.math.RoundingMode

/*
 * The only file in :domain allowed to import java.math (KMP-readiness rule 2, ADR-019).
 *
 * All money code uses [Decimal] and the helpers below instead of calling BigDecimal APIs directly.
 * When the domain moves to Kotlin Multiplatform, `Decimal` becomes an `expect class` whose JVM
 * actual is this typealias. Callers do not change.
 */

/** Arbitrary-precision decimal. On the JVM this is exactly [java.math.BigDecimal] (spec §3 #2). */
typealias Decimal = BigDecimal

/** Fixed scales from spec §3 #2. */
object Scales {
    const val USD = 2
    const val BTC = 8
    const val PRICE = 2
}

/** Parses a plain decimal string such as `"65210.45"`. Throws [NumberFormatException] when invalid. */
fun decimal(value: String): Decimal = BigDecimal(value)

/** Parses a plain decimal string, or returns null when it is not a number. */
fun decimalOrNull(value: String): Decimal? = value.toBigDecimalOrNull()

/** Rounds towards negative infinity at [scale] decimal places. */
fun Decimal.floorTo(scale: Int): Decimal = setScale(scale, RoundingMode.FLOOR)

/** Rounds towards positive infinity at [scale] decimal places. */
fun Decimal.ceilTo(scale: Int): Decimal = setScale(scale, RoundingMode.CEILING)

/**
 * Rescales to [scale] without rounding. Throws [ArithmeticException] if that would lose digits, so
 * money values can never be rounded silently.
 */
fun Decimal.withScaleExact(scale: Int): Decimal = setScale(scale, RoundingMode.UNNECESSARY)

/** `this / divisor`, rounded towards negative infinity at [scale] decimal places. */
fun Decimal.divideFloor(divisor: Decimal, scale: Int): Decimal = divide(divisor, scale, RoundingMode.FLOOR)

/** `this / divisor` rounded half-even at [scale]: for display ratios such as percentages, never money. */
fun Decimal.divideRounded(divisor: Decimal, scale: Int): Decimal = divide(divisor, scale, RoundingMode.HALF_EVEN)

/** Canonical text form with no exponent, used for storage and MAC input (spec §8.2). */
fun Decimal.toPlain(): String = toPlainString()

/** True when the value is strictly greater than zero. */
val Decimal.isPositive: Boolean get() = signum() > 0

/** True when the value is strictly less than zero. */
val Decimal.isNegative: Boolean get() = signum() < 0
