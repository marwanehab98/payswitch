package com.wallet.shortcut

import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.parser.HeuristicTransactionParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeuristicTransactionParserTest {

    @Test
    fun parsesCibEnglishPurchaseWithCardLast4AndCategory() {
        val result = HeuristicTransactionParser.parse(
            appLabel = "CIB Egypt",
            title = "Purchase approved",
            body = "You spent EGP 245.50 at Carrefour Maadi using card ending in 4821. Avail bal EGP 12,000."
        )

        assertTrue(result.isTransaction)
        assertEquals(24550L, result.amountMinor)
        assertEquals("EGP", result.currency)
        assertEquals("Carrefour Maadi", result.merchant)
        assertEquals("4821", result.cardLast4)
        assertEquals(SpendingCategory.GROCERIES, result.category)
    }

    @Test
    fun parsesNbeArabicAlertWithArabicIndicDigits() {
        val result = HeuristicTransactionParser.parse(
            appLabel = "NBE Tap & Pay",
            title = "عملية شراء",
            body = "تم خصم مبلغ ١٥٠٫٧٥ ج.م لدى ستاربكس سيتي ستارز ببطاقة رقم 9012"
        )

        assertTrue(result.isTransaction)
        assertEquals(15075L, result.amountMinor)
        assertEquals("EGP", result.currency)
        assertEquals("ستاربكس سيتي ستارز", result.merchant)
        assertEquals("9012", result.cardLast4)
        assertEquals(SpendingCategory.FOOD_DINING, result.category)
    }

    @Test
    fun parsesGoogleWalletTitleAsMerchant() {
        val result = HeuristicTransactionParser.parse(
            appLabel = "Google Wallet",
            title = "Starbucks",
            body = "Paid LE 180.00 with Visa •••• 3344"
        )

        assertTrue(result.isTransaction)
        assertEquals(18000L, result.amountMinor)
        assertEquals("EGP", result.currency)
        assertEquals("Starbucks", result.merchant)
        assertEquals(SpendingCategory.FOOD_DINING, result.category)
    }

    @Test
    fun parsesBanqueMisrUsdPurchase() {
        val result = HeuristicTransactionParser.parse(
            appLabel = "BM Online",
            title = "Card purchase",
            body = "Purchase of USD 14.99 at Netflix on 12/06 card **7788"
        )

        assertTrue(result.isTransaction)
        assertEquals(1499L, result.amountMinor)
        assertEquals("USD", result.currency)
        assertEquals("Netflix", result.merchant)
        assertEquals("7788", result.cardLast4)
        assertEquals(SpendingCategory.ENTERTAINMENT, result.category)
    }

    @Test
    fun rejectsOtpDeclinedAndPromotions() {
        assertFalse(
            HeuristicTransactionParser.shouldQueueNotification(
                title = "Security Alert",
                body = "Your OTP verification code is 492817. Do not share it."
            )
        )
        assertFalse(
            HeuristicTransactionParser.parse(
                appLabel = "QNB",
                title = "Transaction declined",
                body = "Your purchase of EGP 500.00 at Zara was declined due to insufficient funds."
            ).isTransaction
        )
        assertFalse(
            HeuristicTransactionParser.parse(
                appLabel = "CIB",
                title = "Special offer",
                body = "Get cashback offer up to EGP 1,000 when you use your card!"
            ).isTransaction
        )
    }

    @Test
    fun parsesPaymentMadeToTitleFormat() {
        val result = HeuristicTransactionParser.parse(
            appLabel = "NBE Tap & Pay",
            title = "Payment made to WAT IND MADINTY",
            body = "Amount: 10.00 EGP\nTime: 2026-12-06 15:24:17"
        )

        assertTrue(result.isTransaction)
        assertEquals(1000L, result.amountMinor)
        assertEquals("EGP", result.currency)
        assertEquals("WAT IND MADINTY", result.merchant)
        assertEquals(SpendingCategory.TRANSPORT, result.category)
    }

    @Test
    fun verifyAmountInTextCatchesHallucinatedAmounts() {
        val title = "Purchase"
        val body = "تم خصم ٢٥٠٫٥٠ ج.م لدى كارفور"

        assertTrue(HeuristicTransactionParser.verifyAmountInText(25050L, "EGP", title, body))
        assertFalse(HeuristicTransactionParser.verifyAmountInText(99900L, "EGP", title, body))
        assertFalse(HeuristicTransactionParser.verifyAmountInText(0L, "EGP", title, body))
    }
}
