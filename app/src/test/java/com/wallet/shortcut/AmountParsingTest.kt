package com.wallet.shortcut

import com.wallet.shortcut.data.MAX_AMOUNT_MINOR
import com.wallet.shortcut.data.parseAmountToMinor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountParsingTest {

    @Test
    fun parsesPlainAndGroupedAmounts() {
        assertEquals(24550L, parseAmountToMinor("245.50"))
        assertEquals(24550L, parseAmountToMinor(" 245.5 "))
        assertEquals(123450L, parseAmountToMinor("1,234.50"))
        assertEquals(123400L, parseAmountToMinor("1,234"))
        assertEquals(123456700L, parseAmountToMinor("1,234,567"))
    }

    @Test
    fun treatsSingleTrailingCommaGroupAsDecimalComma() {
        // European / Arabic keyboards: previously became 24550.00 (100x too large)
        assertEquals(24550L, parseAmountToMinor("245,50"))
        assertEquals(24550L, parseAmountToMinor("245,5"))
    }

    @Test
    fun normalizesArabicIndicDigitsAndSeparators() {
        assertEquals(25050L, parseAmountToMinor("٢٥٠٫٥٠"))
        assertEquals(123450L, parseAmountToMinor("١٬٢٣٤٫٥٠"))
        assertEquals(25050L, parseAmountToMinor("۲۵۰.۵۰"))
    }

    @Test
    fun roundsExtraDecimalsHalfUp() {
        assertEquals(1235L, parseAmountToMinor("12.345"))
        assertEquals(1234L, parseAmountToMinor("12.344"))
    }

    @Test
    fun rejectsNonFiniteNonPositiveOversizedAndGarbageInputWithoutThrowing() {
        // "NaN".toDoubleOrNull() is Double.NaN, and NaN.roundToLong() used to crash composition
        assertNull(parseAmountToMinor("NaN"))
        assertNull(parseAmountToMinor("Infinity"))
        assertNull(parseAmountToMinor("-Infinity"))
        assertNull(parseAmountToMinor("1e30"))
        assertNull(parseAmountToMinor(""))
        assertNull(parseAmountToMinor("   "))
        assertNull(parseAmountToMinor("0"))
        assertNull(parseAmountToMinor("0.001"))
        assertNull(parseAmountToMinor("-5"))
        assertNull(parseAmountToMinor("12abc"))
        assertNull(parseAmountToMinor("1.2.3"))
        assertNull(parseAmountToMinor("10000000001"))
    }

    @Test
    fun acceptsTheMaximumAmount() {
        assertEquals(MAX_AMOUNT_MINOR, parseAmountToMinor("1000000000"))
    }
}
