package com.civdevops.binancedemo.domain.money

import org.junit.Assert.assertEquals
import org.junit.Test

class AmountInputTest {

    private val enUs = '.'
    private val deDe = ','
    private val frFr = ','

    // --- parse (strict: what the Review button validates) ---

    @Test
    fun parse_empty_isEmpty() {
        assertEquals(AmountParse.Empty, AmountInput.parse("", enUs, maxDecimals = 2))
    }

    @Test
    fun parse_separatorOnly_isInvalid() {
        assertEquals(AmountParse.Invalid, AmountInput.parse(".", enUs, maxDecimals = 2))
        assertEquals(AmountParse.Invalid, AmountInput.parse(",", deDe, maxDecimals = 2))
    }

    @Test
    fun parse_zero_isValidZero_soTheCallerCanShowTheZeroError() {
        assertEquals(AmountParse.Valid(decimal("0.00")), AmountInput.parse("0", enUs, maxDecimals = 2))
    }

    @Test
    fun parse_exponentNotation_isInvalid() {
        assertEquals(AmountParse.Invalid, AmountInput.parse("1e5", enUs, maxDecimals = 2))
    }

    @Test
    fun parse_tooManyDecimals_reportsTheLimit() {
        assertEquals(AmountParse.TooManyDecimals(8), AmountInput.parse("12.345678901", enUs, maxDecimals = 8))
        assertEquals(AmountParse.TooManyDecimals(2), AmountInput.parse("1.234", enUs, maxDecimals = 2))
    }

    @Test
    fun parse_usesTheLocaleSeparator_andReturnsTheTypeScale() {
        assertEquals(AmountParse.Valid(decimal("1234.50")), AmountInput.parse("1234.5", enUs, maxDecimals = 2))
        assertEquals(AmountParse.Valid(decimal("1234.50")), AmountInput.parse("1234,5", deDe, maxDecimals = 2))
        assertEquals(
            AmountParse.Valid(decimal("0.01534210")),
            AmountInput.parse("0,0153421", frFr, maxDecimals = 8),
        )
    }

    @Test
    fun parse_theOtherLocalesSeparator_isInvalid() {
        assertEquals(AmountParse.Invalid, AmountInput.parse("1,5", enUs, maxDecimals = 2))
        assertEquals(AmountParse.Invalid, AmountInput.parse("1.5", deDe, maxDecimals = 2))
    }

    @Test
    fun parse_leadingOrTrailingSeparator_isAcceptedWhileTyping() {
        assertEquals(AmountParse.Valid(decimal("0.50")), AmountInput.parse(".5", enUs, maxDecimals = 2))
        assertEquals(AmountParse.Valid(decimal("5.00")), AmountInput.parse("5.", enUs, maxDecimals = 2))
    }

    @Test
    fun parse_rejectsSignsSpacesLettersAndGrouping() {
        listOf("-5", "+5", " 5", "5 ", "5a", "1.5a", "1.-5", "1,234.56", "1.2.3", "１２").forEach { input ->
            assertEquals("input '$input'", AmountParse.Invalid, AmountInput.parse(input, enUs, maxDecimals = 2))
        }
    }

    @Test
    fun parse_noDecimalsAllowed_rejectsAnySeparatorDigits() {
        assertEquals(AmountParse.TooManyDecimals(0), AmountInput.parse("5.1", enUs, maxDecimals = 0))
        assertEquals(AmountParse.Valid(decimal("5")), AmountInput.parse("5", enUs, maxDecimals = 0))
    }

    // --- sanitize (lenient: what the text field keeps while typing or pasting) ---

    @Test
    fun sanitize_pastedTextWithSpacesAndLetters_keepsDigitsAndOneSeparator() {
        assertEquals("1000.50", AmountInput.sanitize(" \$1,000.50 USD ", enUs, maxDecimals = 2))
    }

    @Test
    fun sanitize_germanGrouping_isRemoved() {
        assertEquals("1234,56", AmountInput.sanitize("1.234,56", deDe, maxDecimals = 2))
    }

    @Test
    fun sanitize_frenchNarrowNoBreakSpaceGrouping_isRemoved() {
        assertEquals("1234,56", AmountInput.sanitize("1 234,56 €", frFr, maxDecimals = 2))
        assertEquals("1234,56", AmountInput.sanitize("1 234,56", frFr, maxDecimals = 2))
    }

    @Test
    fun sanitize_keepsOnlyTheFirstSeparator() {
        assertEquals("1.23", AmountInput.sanitize("1.2.3", enUs, maxDecimals = 2))
    }

    @Test
    fun sanitize_truncatesExtraDecimals_neverRounds() {
        assertEquals("12.34567890", AmountInput.sanitize("12.345678901", enUs, maxDecimals = 8))
        assertEquals("0.99", AmountInput.sanitize("0.999", enUs, maxDecimals = 2))
    }

    @Test
    fun sanitize_zeroDecimals_dropsTheSeparator() {
        assertEquals("5", AmountInput.sanitize("5.9", enUs, maxDecimals = 0))
    }

    @Test
    fun sanitize_edgeInputs() {
        assertEquals("", AmountInput.sanitize("", enUs, maxDecimals = 2))
        assertEquals("", AmountInput.sanitize("abc", enUs, maxDecimals = 2))
        assertEquals(".", AmountInput.sanitize(".", enUs, maxDecimals = 2))
        assertEquals("0", AmountInput.sanitize("0", enUs, maxDecimals = 2))
        // Exponent notation loses its meaning once letters are stripped; parse() rejects the raw form.
        assertEquals("15", AmountInput.sanitize("1e5", enUs, maxDecimals = 2))
    }

    @Test
    fun sanitizeThenParse_roundTripsAPastedAmount() {
        val cleaned = AmountInput.sanitize("BTC 0.01534210 ", enUs, maxDecimals = 8)
        assertEquals(AmountParse.Valid(decimal("0.01534210")), AmountInput.parse(cleaned, enUs, maxDecimals = 8))
    }
}
