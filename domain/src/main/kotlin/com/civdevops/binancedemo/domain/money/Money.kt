package com.civdevops.binancedemo.domain.money

/*
 * Fixed-scale money types (spec §3 #2). Values are always held at their type's scale, and
 * construction never rounds: excess precision throws ArithmeticException. Rounding happens only in
 * TradingEngine, where the house-favouring rules of spec §3 #3 apply.
 */

/** US dollars at 2 decimal places. The UI always says USD, never USDT (A1). */
@JvmInline
value class Usd private constructor(val value: Decimal) : Comparable<Usd> {
    operator fun plus(other: Usd): Usd = Usd(value + other.value)
    operator fun minus(other: Usd): Usd = Usd(value - other.value)
    override fun compareTo(other: Usd): Int = value.compareTo(other.value)
    val isPositive: Boolean get() = value.isPositive
    val isNegative: Boolean get() = value.isNegative
    fun toPlain(): String = value.toPlain()
    override fun toString(): String = "USD ${toPlain()}"

    companion object {
        const val SCALE = Scales.USD
        val ZERO: Usd = of(decimal("0"))
        fun of(value: Decimal): Usd = Usd(value.withScaleExact(SCALE))
        fun parse(text: String): Usd = of(decimal(text))
        fun parseOrNull(text: String): Usd? = decimalOrNull(text)?.let { runCatchingArithmetic { of(it) } }
    }
}

/** Bitcoin at 8 decimal places (1 satoshi = 0.00000001 BTC). */
@JvmInline
value class Btc private constructor(val value: Decimal) : Comparable<Btc> {
    operator fun plus(other: Btc): Btc = Btc(value + other.value)
    operator fun minus(other: Btc): Btc = Btc(value - other.value)
    override fun compareTo(other: Btc): Int = value.compareTo(other.value)
    val isPositive: Boolean get() = value.isPositive
    val isNegative: Boolean get() = value.isNegative
    fun toPlain(): String = value.toPlain()
    override fun toString(): String = "BTC ${toPlain()}"

    companion object {
        const val SCALE = Scales.BTC
        val ZERO: Btc = of(decimal("0"))
        val ONE_SATOSHI: Btc = of(decimal("0.00000001"))
        fun of(value: Decimal): Btc = Btc(value.withScaleExact(SCALE))
        fun parse(text: String): Btc = of(decimal(text))
        fun parseOrNull(text: String): Btc? = decimalOrNull(text)?.let { runCatchingArithmetic { of(it) } }
    }
}

/** BTC/USD price at 2 decimal places (the BTCUSDT tick size is 0.01). */
@JvmInline
value class Price private constructor(val value: Decimal) : Comparable<Price> {
    override fun compareTo(other: Price): Int = value.compareTo(other.value)
    val isPositive: Boolean get() = value.isPositive
    fun toPlain(): String = value.toPlain()
    override fun toString(): String = "PRICE ${toPlain()}"

    companion object {
        const val SCALE = Scales.PRICE
        fun of(value: Decimal): Price = Price(value.withScaleExact(SCALE))
        fun parse(text: String): Price = of(decimal(text))
        fun parseOrNull(text: String): Price? = decimalOrNull(text)?.let { runCatchingArithmetic { of(it) } }
    }
}

private inline fun <T> runCatchingArithmetic(block: () -> T): T? = try {
    block()
} catch (_: ArithmeticException) {
    null
}
