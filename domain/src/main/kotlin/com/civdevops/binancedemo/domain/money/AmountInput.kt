package com.civdevops.binancedemo.domain.money

/** Result of parsing the amount typed in the trade sheet. */
sealed interface AmountParse {
    data object Empty : AmountParse
    data object Invalid : AmountParse
    data class TooManyDecimals(val maxDecimals: Int) : AmountParse
    data class Valid(val value: Decimal) : AmountParse
}

/**
 * Rules for the trade sheet amount field. The decimal separator for the locale gets passed in so
 * this stays plain Kotlin.
 *
 * - [sanitize] is forgiving: runs on every edit and paste, keeps only digits and the first decimal
 *   separator, and cuts off (doesn't round) extra decimals.
 * - [parse] is strict: checks exactly what's in the field before Review gets enabled.
 */
object AmountInput {

    fun sanitize(raw: String, decimalSeparator: Char, maxDecimals: Int): String {
        val out = StringBuilder(raw.length)
        var seenSeparator = false
        var decimals = 0
        for (c in raw) {
            when {
                c.isAsciiDigit() && !seenSeparator -> out.append(c)

                c.isAsciiDigit() && decimals < maxDecimals -> {
                    out.append(c)
                    decimals++
                }

                c == decimalSeparator && !seenSeparator -> {
                    seenSeparator = true
                    if (maxDecimals > 0) out.append(c)
                }
            }
        }
        return out.toString()
    }

    fun parse(text: String, decimalSeparator: Char, maxDecimals: Int): AmountParse {
        if (text.isEmpty()) return AmountParse.Empty
        val parts = text.split(decimalSeparator)
        val integerPart = parts[0]
        val fractionPart = parts.getOrNull(1).orEmpty()
        val wellFormed = parts.size <= 2 &&
            integerPart.all { it.isAsciiDigit() } &&
            fractionPart.all { it.isAsciiDigit() } &&
            (integerPart.isNotEmpty() || fractionPart.isNotEmpty())
        return when {
            !wellFormed -> AmountParse.Invalid

            fractionPart.length > maxDecimals -> AmountParse.TooManyDecimals(maxDecimals)

            else -> {
                val plain = "${integerPart.ifEmpty { "0" }}.${fractionPart.ifEmpty { "0" }}"
                // Fraction length was already checked, so this only pads zeros.
                AmountParse.Valid(decimal(plain).withScaleExact(maxDecimals))
            }
        }
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
}
