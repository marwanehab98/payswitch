package com.wallet.shortcut

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationStatus
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.parser.AiParseOutcome
import com.wallet.shortcut.parser.AiTransactionParser
import com.wallet.shortcut.parser.HeuristicTransactionParser
import com.wallet.shortcut.parser.TransactionSyncEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TransactionSyncEngineTest {

    private lateinit var context: Context
    private lateinit var db: PaySwitchDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TrackedAppsPreferences.setAiParserEnabled(context, true)
        db = PaySwitchDatabase(context, "test_sync_${System.nanoTime()}.db")
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun usesAiParserWhenReadyAndValid() = runBlocking {
        db.enqueueRawNotification(
            packageName = "com.cib.pay",
            appLabel = "CIB",
            title = "Purchase approved",
            body = "You spent EGP 310.00 at TBS Bakery card 4411",
            postedAtMs = 1_733_500_000_000L
        )

        val fakeAi = FakeAiParser(
            status = AiParserStatus.READY,
            parseBlock = { _, _, _ ->
                AiParseOutcome.Parsed(
                    ParsedTransactionCandidate(
                        isTransaction = true,
                        amountMinor = 31000L,
                        currency = "EGP",
                        merchant = "TBS Bakery",
                        category = SpendingCategory.FOOD_DINING,
                        cardLast4 = "4411"
                    )
                )
            }
        )

        val engine = TransactionSyncEngine(db, fakeAi)
        val result = engine.syncPendingNotifications(context)

        assertEquals(1, result.processedCount)
        assertEquals(1, result.savedAiCount)
        assertEquals(0, result.savedLocalCount)

        val saved = db.getAllTransactions().single()
        assertEquals(ParseSource.AI, saved.parseSource)
        assertEquals(31000L, saved.amountMinor)
        assertEquals("TBS Bakery", saved.merchant)
        assertEquals(RawNotificationStatus.PARSED_AI, db.getRecentRawNotifications().single().status)
    }

    @Test
    fun fallsBackToHeuristicWhenAiFailsOrHallucinatesAndUpgradesOnReparse() = runBlocking {
        db.enqueueRawNotification(
            packageName = "com.nbe.pay",
            appLabel = "NBE",
            title = "Purchase",
            body = "You spent EGP 245.50 at Carrefour Maadi using card ending in 9988",
            postedAtMs = 1_733_500_100_000L
        )

        val failingAi = FakeAiParser(
            status = AiParserStatus.READY,
            parseBlock = { _, title, body ->
                // Simulate hallucination rejected by guardrail
                if (!HeuristicTransactionParser.verifyAmountInText(99999L, title, body)) {
                    AiParseOutcome.Failed("AI amount did not match notification text")
                } else {
                    AiParseOutcome.Failed("Unexpected")
                }
            }
        )

        val engine1 = TransactionSyncEngine(db, failingAi)
        val res1 = engine1.syncPendingNotifications(context)
        assertEquals(0, res1.savedAiCount)
        assertEquals(1, res1.savedLocalCount)

        val localTx = db.getAllTransactions().single()
        assertEquals(ParseSource.HEURISTIC, localTx.parseSource)
        assertEquals(24550L, localTx.amountMinor)
        assertEquals("Carrefour Maadi", localTx.merchant)

        // Now simulate Gemini Nano becoming available/accurate and re-parsing local rows
        val goodAi = FakeAiParser(
            status = AiParserStatus.READY,
            parseBlock = { _, _, _ ->
                AiParseOutcome.Parsed(
                    ParsedTransactionCandidate(
                        isTransaction = true,
                        amountMinor = 24550L,
                        currency = "EGP",
                        merchant = "Carrefour Hypermarket",
                        category = SpendingCategory.GROCERIES,
                        cardLast4 = "9988"
                    )
                )
            }
        )
        val engine2 = TransactionSyncEngine(db, goodAi)
        val upgraded = engine2.reparseHeuristicTransactions(context)
        assertEquals(1, upgraded)

        val upgradedTx = db.getAllTransactions().single()
        assertEquals(ParseSource.AI, upgradedTx.parseSource)
        assertEquals("Carrefour Hypermarket", upgradedTx.merchant)
    }

    @Test
    fun ignoresPromotionalNotificationsWhenAiMarksFalse() = runBlocking {
        db.enqueueRawNotification(
            packageName = "com.cib.pay",
            appLabel = "CIB",
            title = "Special Offer",
            body = "Enjoy 20% off at restaurants up to EGP 200",
            postedAtMs = 1_733_500_200_000L
        )

        val fakeAi = FakeAiParser(
            status = AiParserStatus.READY,
            parseBlock = { _, _, _ ->
                AiParseOutcome.Parsed(ParsedTransactionCandidate(isTransaction = false))
            }
        )

        val engine = TransactionSyncEngine(db, fakeAi)
        val result = engine.syncPendingNotifications(context)
        assertEquals(1, result.ignoredCount)
        assertEquals(0, db.getAllTransactions().size)
        assertEquals(RawNotificationStatus.IGNORED, db.getRecentRawNotifications().single().status)
    }

    private class FakeAiParser(
        private val status: AiParserStatus,
        private val parseBlock: suspend (String, String, String) -> AiParseOutcome
    ) : AiTransactionParser {
        override suspend fun checkStatus(): AiParserStatus = status
        override suspend fun ensureDownloaded(onProgress: (String) -> Unit): AiParserStatus = status
        override suspend fun parse(appLabel: String, title: String, body: String): AiParseOutcome =
            parseBlock(appLabel, title, body)
        override fun close() = Unit
    }
}
