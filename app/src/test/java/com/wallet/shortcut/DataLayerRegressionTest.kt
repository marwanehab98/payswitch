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
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.AiParseOutcome
import com.wallet.shortcut.parser.AiTransactionParser
import com.wallet.shortcut.parser.TransactionSyncEngine
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Regression tests for audit findings #1, #8, #10, #15 and #20 in the data/sync layer. */
@RunWith(RobolectricTestRunner::class)
class DataLayerRegressionTest {

    private lateinit var context: Context
    private lateinit var db: PaySwitchDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TrackedAppsPreferences.setAiParserEnabled(context, true)
        db = PaySwitchDatabase(context, "test_regression_${System.nanoTime()}.db")
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun syncDrainsEveryPendingNotificationNotJustTheFirstBatch() = runTest {
        repeat(120) { i -> enqueuePurchase(i) }
        assertEquals(120, db.countPendingRawNotifications())

        val engine = TransactionSyncEngine(db, FakeAiParser(AiParserStatus.UNAVAILABLE))
        val progress = mutableListOf<Pair<Int, Int>>()
        val result = engine.syncPendingNotifications(context) { p, t -> progress += p to t }

        assertEquals(120, result.processedCount)
        assertEquals(0, db.countPendingRawNotifications())
        assertEquals(120 to 120, progress.last())
    }

    @Test
    fun pruningNeverDeletesUnprocessedPendingNotifications() {
        repeat(30) { i -> enqueuePurchase(i) }
        val processedIds = db.getPendingRawNotifications(limit = 25).map { it.id }
        processedIds.forEach { db.updateRawNotificationStatus(it, RawNotificationStatus.IGNORED) }

        db.pruneOldRawNotifications(keepCount = 10)

        // 5 untouched PENDING rows survive, plus the 10 most recent processed rows
        assertEquals(5, db.countPendingRawNotifications())
        assertEquals(15, db.getRecentRawNotifications(limit = 100).size)
    }

    @Test
    fun cancellationDuringAiParsingLeavesRemainingNotificationsPending() = runTest {
        repeat(5) { i -> enqueuePurchase(i) }
        val firstParseStarted = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<AiParseOutcome>()
        val engine = TransactionSyncEngine(
            db,
            FakeAiParser(AiParserStatus.READY) { _, _, _ ->
                firstParseStarted.complete(Unit)
                neverCompletes.await()
            }
        )

        val job = async { engine.syncPendingNotifications(context) }
        firstParseStarted.await()
        job.cancel()
        val cancelled = runCatching { job.await() }.exceptionOrNull()

        assertTrue(cancelled is CancellationException)
        // Before the fix every remaining row was downgraded to IGNORED / PARSED_LOCAL with
        // lastError = "Job was cancelled".
        assertEquals(5, db.countPendingRawNotifications())
        assertTrue(db.getAllTransactions().isEmpty())
    }

    @Test
    fun upsertPreservesNoteCreationTimeAndManualEdits() {
        val original = transaction(dedupKey = "k1", merchant = "Costa", source = ParseSource.HEURISTIC)
            .copy(note = "Team coffee", createdAtMs = 1_000L)
        val id = db.upsertTransaction(original)

        db.upsertTransaction(original.copy(merchant = "Costa Coffee", note = null, createdAtMs = 9_999L))
        val updated = db.getAllTransactions().single { it.id == id }
        assertEquals("Costa Coffee", updated.merchant)
        assertEquals("Team coffee", updated.note)
        assertEquals(1_000L, updated.createdAtMs)

        // A row the user corrected by hand is never overwritten by a re-sync
        db.updateTransaction(updated.copy(merchant = "My Costa", parseSource = ParseSource.MANUAL))
        db.upsertTransaction(original.copy(merchant = "COSTA AUTO"))
        assertEquals("My Costa", db.getAllTransactions().single { it.id == id }.merchant)
    }

    @Test
    fun csvExportNeutralizesFormulasAndKeepsNegativeSign() {
        val csv = PaySwitchDatabase.exportTransactionsToCsv(
            listOf(
                transaction(dedupKey = "a", merchant = "=HYPERLINK(\"http://x\",\"y\")").copy(
                    walletLabel = "+cmd",
                    note = "@SUM(A1)",
                    amountMinor = -50L
                )
            )
        )
        val row = csv.trim().lines()[1]
        assertTrue(row, row.contains("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\""))
        assertTrue(row, row.contains(",'+cmd,"))
        assertTrue(row, row.endsWith(",'@SUM(A1)"))
        assertTrue(row, row.contains(",-0.50,"))
        assertFalse(row, row.contains(",'-0.50,"))
    }

    @Test
    fun duplicatesStraddlingAFiveMinuteBucketBoundaryAreDropped() {
        val window = 5 * 60 * 1000L
        val boundary = (1_733_500_000_000L / window + 1) * window

        val first = enqueue(body = "You spent EGP 85.00 at Costa", postedAtMs = boundary - 10_000L)
        // Fixed buckets put these 20 s apart alerts in different buckets; before the fix both were queued.
        val repost = enqueue(body = "You  spent EGP 85.00 at COSTA ", postedAtMs = boundary + 10_000L)

        assertTrue(first > 0L)
        assertEquals(-1L, repost)
        assertEquals(1, db.countPendingRawNotifications())
    }

    @Test
    fun slidingWindowKeepsGenuinelyDistinctNotifications() {
        val window = 5 * 60 * 1000L
        val t0 = 1_733_500_000_000L
        enqueue(body = "You spent EGP 85.00 at Costa", postedAtMs = t0)

        // Same text just outside the window: a second, separate purchase
        assertTrue(enqueue(body = "You spent EGP 85.00 at Costa", postedAtMs = t0 + window + 1) > 0L)
        // Different text inside the window
        assertTrue(enqueue(body = "You spent EGP 90.00 at Costa", postedAtMs = t0 + 1_000L) > 0L)
        // Same text from a different app inside the window
        assertTrue(enqueue(body = "You spent EGP 85.00 at Costa", postedAtMs = t0 + 2_000L, pkg = "eg.com.nbe") > 0L)
        // A duplicate is also detected when it arrives with an earlier timestamp
        assertEquals(-1L, enqueue(body = "You spent EGP 85.00 at Costa", postedAtMs = t0 - 60_000L))

        assertEquals(4, db.countPendingRawNotifications())
    }

    private fun enqueue(body: String, postedAtMs: Long, pkg: String = "com.cib.pay"): Long =
        db.enqueueRawNotification(
            packageName = pkg,
            appLabel = "Bank",
            title = "Purchase approved",
            body = body,
            postedAtMs = postedAtMs
        )

    private fun enqueuePurchase(i: Int) {
        db.enqueueRawNotification(
            packageName = "com.cib.pay",
            appLabel = "CIB",
            title = "Purchase approved",
            body = "You spent EGP ${100 + i}.00 at Costa Coffee",
            postedAtMs = 1_733_500_000_000L + i * 600_000L
        )
    }

    private fun transaction(dedupKey: String, merchant: String, source: ParseSource = ParseSource.AI) =
        TransactionRecord(
            dedupKey = dedupKey,
            sourcePackage = "com.cib.pay",
            walletLabel = "CIB",
            amountMinor = 12_500L,
            currency = "EGP",
            merchant = merchant,
            category = SpendingCategory.FOOD_DINING,
            transactionTimeMs = 1_733_500_000_000L,
            parseSource = source,
            rawTitle = "Purchase",
            rawBody = "Spent EGP 125.00 at $merchant"
        )

    private class FakeAiParser(
        private val status: AiParserStatus,
        private val parseBlock: suspend (String, String, String) -> AiParseOutcome = { _, _, _ ->
            AiParseOutcome.Parsed(ParsedTransactionCandidate(isTransaction = false))
        }
    ) : AiTransactionParser {
        override suspend fun checkStatus(): AiParserStatus = status
        override suspend fun ensureDownloaded(onProgress: (String) -> Unit): AiParserStatus = status
        override suspend fun parse(appLabel: String, title: String, body: String): AiParseOutcome =
            parseBlock(appLabel, title, body)
    }
}
