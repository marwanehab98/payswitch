package com.wallet.shortcut

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationStatus
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import java.util.Calendar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PaySwitchDatabaseTest {

    private lateinit var db: PaySwitchDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = PaySwitchDatabase(context, "test_payswitch_${System.nanoTime()}.db")
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun enqueuesDeduplicatesAndUpdatesRawNotifications() {
        val t0 = 1_700_000_000_000L
        val firstId = db.enqueueRawNotification(
            packageName = "com.cib.pay",
            appLabel = "CIB",
            title = "Purchase",
            body = "Spent EGP 100 at Costa",
            postedAtMs = t0
        )
        val duplicateId = db.enqueueRawNotification(
            packageName = "com.cib.pay",
            appLabel = "CIB",
            title = "Purchase",
            body = "Spent   EGP 100 at Costa",
            postedAtMs = t0 + 10_000L
        )

        assertTrue(firstId > 0L)
        assertEquals(-1L, duplicateId)

        val pending = db.getPendingRawNotifications()
        assertEquals(1, pending.size)
        assertEquals(RawNotificationStatus.PENDING, pending.first().status)

        db.updateRawNotificationStatus(firstId, RawNotificationStatus.PARSED_AI)
        assertEquals(0, db.getPendingRawNotifications().size)
        assertEquals(RawNotificationStatus.PARSED_AI, db.getRecentRawNotifications().first().status)
    }

    @Test
    fun supportsCrudMonthlyFilteringAndHeuristicQuery() {
        val novTime = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 15, 14, 30, 0)
        }.timeInMillis
        val decTime = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 6, 10, 0, 0)
        }.timeInMillis

        val id1 = db.upsertTransaction(
            TransactionRecord(
                dedupKey = "k1",
                sourcePackage = "com.cib.pay",
                walletLabel = "CIB",
                amountMinor = 12500L,
                currency = "EGP",
                merchant = "Costa Coffee",
                category = SpendingCategory.FOOD_DINING,
                cardLast4 = "4821",
                transactionTimeMs = decTime,
                parseSource = ParseSource.HEURISTIC,
                rawTitle = "Purchase",
                rawBody = "Spent EGP 125.00 at Costa Coffee"
            )
        )
        val id2 = db.upsertTransaction(
            TransactionRecord(
                dedupKey = "k2",
                sourcePackage = "com.google.android.apps.walletnfcrel",
                walletLabel = "Google Wallet",
                amountMinor = 50000L,
                currency = "EGP",
                merchant = "Carrefour",
                category = SpendingCategory.GROCERIES,
                transactionTimeMs = novTime,
                parseSource = ParseSource.AI
            )
        )

        assertEquals(2, db.getAllTransactions().size)
        assertEquals(1, db.getTransactionsForMonth(2026, 12).size)
        assertEquals("Costa Coffee", db.getTransactionsForMonth(2026, 12).first().merchant)
        assertEquals(1, db.getHeuristicTransactions().size)

        val updated = db.getAllTransactions().first { it.id == id1 }.copy(
            merchant = "Costa Maadi",
            note = "Morning latte"
        )
        assertTrue(db.updateTransaction(updated))
        assertEquals("Costa Maadi", db.getAllTransactions().first { it.id == id1 }.merchant)

        assertTrue(db.deleteTransaction(id2))
        assertEquals(1, db.getAllTransactions().size)
    }

    @Test
    fun exportsRfc4180EscapedCsv() {
        val tx = TransactionRecord(
            id = 1L,
            dedupKey = "k-csv",
            sourcePackage = "com.cib.pay",
            walletLabel = "CIB, Egypt",
            amountMinor = 24550L,
            currency = "EGP",
            merchant = "Joe's \"Cafe\"",
            category = SpendingCategory.FOOD_DINING,
            cardLast4 = "1234",
            transactionTimeMs = 1_733_500_000_000L,
            parseSource = ParseSource.AI,
            note = "Lunch, team"
        )
        val csv = PaySwitchDatabase.exportTransactionsToCsv(listOf(tx))
        val lines = csv.trim().lines()
        assertEquals(2, lines.size)
        assertEquals("Date,Time,Wallet,Merchant,Category,Amount,Currency,Card,Source,Note", lines[0])
        assertTrue(lines[1].contains("\"CIB, Egypt\""))
        assertTrue(lines[1].contains("\"Joe's \"\"Cafe\"\"\""))
        assertTrue(lines[1].contains("245.50"))
        assertTrue(lines[1].contains("\"Lunch, team\""))
    }
}
