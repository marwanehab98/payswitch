package com.wallet.shortcut

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationStatus
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.data.currencyFractionDigits
import com.wallet.shortcut.data.formatMinorAmount
import com.wallet.shortcut.data.minorToPlainDecimal
import com.wallet.shortcut.data.parseAmountToMinor
import com.wallet.shortcut.parser.HeuristicTransactionParser
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 3-decimal currencies (KWD & co.), the v1 → v2 amount migration, and raw-text retention. */
@RunWith(RobolectricTestRunner::class)
class CurrencyAndRetentionTest {

    private lateinit var context: Context
    private val openDatabases = mutableListOf<PaySwitchDatabase>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        openDatabases.forEach { it.close() }
    }

    @Test
    fun amountsUseTheCurrencysMinorUnits() {
        assertEquals(3, currencyFractionDigits("KWD"))
        assertEquals(0, currencyFractionDigits("JPY"))
        assertEquals(2, currencyFractionDigits("EGP"))
        assertEquals(2, currencyFractionDigits("not-a-code"))

        assertEquals(12_345L, parseAmountToMinor("12.345", "KWD"))
        assertEquals(1_235L, parseAmountToMinor("12.345", "EGP"))
        assertEquals(1_500L, parseAmountToMinor("1500", "JPY"))

        assertEquals("KWD 1,234.500", formatMinorAmount(1_234_500L, "KWD"))
        assertEquals("JPY 1,500", formatMinorAmount(1_500L, "JPY"))
        assertEquals("-EGP 12.05", formatMinorAmount(-1_205L, "EGP"))
        assertEquals("12.345", minorToPlainDecimal(12_345L, "KWD"))
    }

    @Test
    fun heuristicParserReadsThreeDecimalAmounts() {
        val parsed = HeuristicTransactionParser.parse(
            appLabel = "NBK",
            title = "Purchase",
            body = "Purchase of KWD 12.345 at Avenues Mall approved"
        )
        assertTrue(parsed.isTransaction)
        assertEquals("KWD", parsed.currency)
        assertEquals(12_345L, parsed.amountMinor)
        assertTrue(HeuristicTransactionParser.verifyAmountInText(12_345L, "KWD", "Purchase", "KWD 12.345"))
    }

    @Test
    fun csvExportWritesThreeDecimalAmounts() {
        val csv = PaySwitchDatabase.exportTransactionsToCsv(
            listOf(tx("k", amountMinor = 12_345L, currency = "KWD", timeMs = 0L)),
            zone = ZoneOffset.UTC
        )
        assertTrue(csv.lines()[1], csv.lines()[1].contains(",12.345,KWD,"))
    }

    @Test
    fun upgradingFromVersion1RescalesAmountsWithoutTouchingTwoDecimalCurrencies() {
        val name = "test_v1_${System.nanoTime()}.db"
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { v1 ->
            v1.execSQL(V1_TRANSACTIONS_DDL)
            v1.execSQL(V1_RAW_DDL)
            // v1 stored every currency in hundredths.
            insertV1(v1, "kwd", 1_234L, "KWD") // KWD 12.34
            insertV1(v1, "jpy", 150_000L, "JPY") // JPY 1500.00
            insertV1(v1, "egp", 2_550L, "EGP") // EGP 25.50
            v1.version = 1
        }

        val db = PaySwitchDatabase(context, name).also { openDatabases += it }
        val byKey = db.getAllTransactions().associateBy { it.dedupKey }
        assertEquals(12_340L, byKey.getValue("kwd").amountMinor)
        assertEquals(1_500L, byKey.getValue("jpy").amountMinor)
        assertEquals(2_550L, byKey.getValue("egp").amountMinor)
        assertEquals("KWD 12.340", byKey.getValue("kwd").formattedAmount())
    }

    @Test
    fun rawTextOlderThanTheRetentionWindowIsPurged() {
        val db = PaySwitchDatabase(context, "test_retention_${System.nanoTime()}.db").also { openDatabases += it }
        val now = 100L * DAY
        val oldTime = now - 40 * DAY
        val recentTime = now - 2 * DAY

        val oldProcessed = db.enqueueRawNotification("com.bank", "Bank", "Purchase", "EGP 10 old", oldTime)
        db.updateRawNotificationStatus(oldProcessed, RawNotificationStatus.PARSED_LOCAL)
        db.enqueueRawNotification("com.bank", "Bank", "Purchase", "EGP 20 old pending", oldTime)
        db.enqueueRawNotification("com.bank", "Bank", "Purchase", "EGP 30 recent", recentTime)
        db.upsertTransaction(tx("old", timeMs = oldTime, rawBody = "EGP 10 old"))
        db.upsertTransaction(tx("recent", timeMs = recentTime, rawBody = "EGP 30 recent"))

        db.purgeRawTextOlderThan(now - 30 * DAY)

        val bodies = db.getRecentRawNotifications(limit = 10).map { it.body }.toSet()
        assertEquals(setOf("EGP 20 old pending", "EGP 30 recent"), bodies)
        val byKey = db.getAllTransactions().associateBy { it.dedupKey }
        assertNull(byKey.getValue("old").rawBody)
        assertEquals(1_000L, byKey.getValue("old").amountMinor) // parsed fields are kept
        assertEquals("EGP 30 recent", byKey.getValue("recent").rawBody)
    }

    private fun tx(key: String, amountMinor: Long = 1_000L, currency: String = "EGP", timeMs: Long, rawBody: String? = null) =
        TransactionRecord(
            dedupKey = key,
            sourcePackage = "com.bank",
            walletLabel = "Bank",
            amountMinor = amountMinor,
            currency = currency,
            merchant = "Shop",
            category = SpendingCategory.OTHER,
            transactionTimeMs = timeMs,
            parseSource = ParseSource.HEURISTIC,
            rawTitle = rawBody?.let { "Purchase" },
            rawBody = rawBody
        )

    private fun insertV1(db: SQLiteDatabase, key: String, amountMinor: Long, currency: String) {
        db.execSQL(
            "INSERT INTO transactions (dedup_key, source_package, wallet_label, amount_minor, currency, " +
                "merchant, category, transaction_time_ms, parse_source, created_at_ms) " +
                "VALUES (?, 'com.bank', 'Bank', ?, ?, 'Shop', 'OTHER', 0, 'HEURISTIC', 0)",
            arrayOf<Any>(key, amountMinor, currency)
        )
    }

    private companion object {
        const val DAY = 24L * 60 * 60 * 1000

        /** Schema exactly as shipped in v1 (app 2.0.x). */
        const val V1_TRANSACTIONS_DDL = """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dedup_key TEXT UNIQUE NOT NULL,
                source_package TEXT NOT NULL,
                wallet_label TEXT NOT NULL,
                amount_minor INTEGER NOT NULL,
                currency TEXT NOT NULL,
                merchant TEXT NOT NULL,
                category TEXT NOT NULL,
                card_last4 TEXT,
                transaction_time_ms INTEGER NOT NULL,
                parse_source TEXT NOT NULL,
                raw_title TEXT,
                raw_body TEXT,
                note TEXT,
                created_at_ms INTEGER NOT NULL
            )
        """
        const val V1_RAW_DDL = """
            CREATE TABLE raw_notifications (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                dedup_key TEXT UNIQUE NOT NULL,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                posted_at_ms INTEGER NOT NULL,
                status TEXT NOT NULL,
                last_error TEXT
            )
        """
    }
}
