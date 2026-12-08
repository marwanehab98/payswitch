package com.wallet.shortcut

import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.parser.HeuristicTransactionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for audit finding #13 (parser accuracy). */
class HeuristicParserRegressionTest {

    @Test
    fun rejects3dsOtpMessagesEvenWhenTheyQuoteAPurchaseAmount() {
        val title = "Verification"
        val body = "Your OTP verification code for EGP 500.00 at Amazon is 492817"
        assertFalse(HeuristicTransactionParser.shouldQueueNotification(title, body))
        assertFalse(HeuristicTransactionParser.parse("CIB", title, body).isTransaction)

        val reversed = "492817 is your one-time password for a purchase of EGP 500.00 at Noon"
        assertFalse(HeuristicTransactionParser.shouldQueueNotification("Bank", reversed))
        assertFalse(HeuristicTransactionParser.parse("CIB", "Bank", reversed).isTransaction)

        val arabic = "رمز التحقق الخاص بعملية شراء بمبلغ 500 ج.م هو 492817"
        assertFalse(HeuristicTransactionParser.parse("NBE", "", arabic).isTransaction)
    }

    @Test
    fun keepsPurchaseAlertsThatOnlyCarryAnOtpSafetyDisclaimer() {
        val body = "You spent EGP 120.00 at Starbucks using card ending in 4821. Never share your OTP with anyone."
        assertTrue(HeuristicTransactionParser.shouldQueueNotification("Purchase approved", body))
        val parsed = HeuristicTransactionParser.parse("CIB", "Purchase approved", body)
        assertTrue(parsed.isTransaction)
        assertEquals(12000L, parsed.amountMinor)
    }

    @Test
    fun recognizesArabicSarAndAedShorthandsWrittenWithSpacesOrWithoutDots() {
        assertEquals("SAR", HeuristicTransactionParser.normalizeCurrency("ر س"))
        assertEquals("SAR", HeuristicTransactionParser.normalizeCurrency("ر.س"))
        assertEquals("SAR", HeuristicTransactionParser.normalizeCurrency("رس"))
        assertEquals("AED", HeuristicTransactionParser.normalizeCurrency("د إ"))
        assertEquals("AED", HeuristicTransactionParser.normalizeCurrency("د.إ"))
        assertEquals("EGP", HeuristicTransactionParser.normalizeCurrency("ج.م"))
        assertEquals("EGP", HeuristicTransactionParser.normalizeCurrency("جنيه مصري"))

        val parsed = HeuristicTransactionParser.parse("Al Rajhi", "عملية شراء", "تم خصم 150 ر س لدى جرير")
        assertTrue(parsed.isTransaction)
        assertEquals("SAR", parsed.currency)
        assertEquals(15000L, parsed.amountMinor)
    }

    @Test
    fun shortCategoryKeywordsOnlyMatchWholeWords() {
        assertNotEquals(
            SpendingCategory.TRANSPORT,
            HeuristicTransactionParser.inferCategory("Mobile wallet top-up")
        )
        assertNotEquals(
            SpendingCategory.BILLS_UTILITIES,
            HeuristicTransactionParser.inferCategory("Card purchase", "we charged your card")
        )
        assertNotEquals(
            SpendingCategory.HEALTH,
            HeuristicTransactionParser.inferCategory("B.Laban")
        )
        assertNotEquals(
            SpendingCategory.SHOPPING,
            HeuristicTransactionParser.inferCategory("Card purchase", "ref 0x2b9f")
        )

        // Whole-word matches still work
        assertEquals(SpendingCategory.TRANSPORT, HeuristicTransactionParser.inferCategory("Mobil Nasr City"))
        assertEquals(SpendingCategory.BILLS_UTILITIES, HeuristicTransactionParser.inferCategory("WE"))
        assertEquals(SpendingCategory.HEALTH, HeuristicTransactionParser.inferCategory("Alfa Lab"))
        assertEquals(SpendingCategory.FOOD_DINING, HeuristicTransactionParser.inferCategory("TBS"))
    }

    @Test
    fun picksThePurchaseAmountWhenTheAlertLeadsWithTheBalance() {
        val parsed = HeuristicTransactionParser.parse(
            appLabel = "QNB",
            title = "Card transaction",
            body = "Available balance EGP 9,500.00. Purchase of EGP 250.00 at Carrefour Maadi"
        )
        assertTrue(parsed.isTransaction)
        assertEquals(25000L, parsed.amountMinor)

        val trailingBalance = HeuristicTransactionParser.parse(
            appLabel = "CIB",
            title = "Purchase approved",
            body = "You spent EGP 75.00 at Costa. Avail bal: EGP 900.00"
        )
        assertEquals(7500L, trailingBalance.amountMinor)
    }

    @Test
    fun balanceOnlyAlertsAreNotTransactions() {
        val parsed = HeuristicTransactionParser.parse(
            appLabel = "QNB",
            title = "Balance update",
            body = "Your available balance is EGP 9,500.00"
        )
        assertFalse(parsed.isTransaction)
    }
}
