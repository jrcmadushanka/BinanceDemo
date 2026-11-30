package com.civdevops.binancedemo.domain.money

/** Result of parsing an amount typed into the trade sheet (spec §6.6). */
sealed interface AmountParse {
    data object Empty : AmountParse
    data object Invalid : AmountParse
    data class TooManyDecimals(val maxDecimals: Int) : AmountParse
    data class Valid(val value: Decimal) : AmountParse
}

/**
 * Amount input rules for the trade sheet (spec §6.6). The locale's decimal separator is passed in, so
 * this stays pure Kotlin (spec §4.4 rule 8).
 *
 * - [sanitize] is lenient: it is applied to every edit and paste, and keeps only ASCII digits and the
 *   first decimal separator, truncating (never rounding) extra decimals.
 * - [parse] is strict: it validates exactly what the field holds before Review is enabled.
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
                // Exact: the fraction length was checked above, so rescaling only pads zeros.
                AmountParse.Valid(decimal(plain).withScaleExact(maxDecimals))
            }
        }
    }

    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'
}
