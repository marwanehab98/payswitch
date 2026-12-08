package com.wallet.shortcut

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.AiParseOutcome
import com.wallet.shortcut.parser.AiTransactionParser
import com.wallet.shortcut.parser.TransactionSyncEngine
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WalletViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var app: Application
    private lateinit var db: PaySwitchDatabase

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        app = ApplicationProvider.getApplicationContext()
        TrackedAppsPreferences.setAiParserEnabled(app, true)
        db = PaySwitchDatabase(app, "test_vm_${System.nanoTime()}.db")
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun manualTransactionsAreSavedAndExposedThroughUiState() = runTest(dispatcher) {
        val vm = viewModel(FakeAiParser())

        vm.addManualTransaction("Bakery", 4_250L, "EGP", SpendingCategory.FOOD_DINING, "Bread")
        advanceUntilIdle()

        val tx = vm.uiState.value.transactions.single()
        assertEquals("Bakery", tx.merchant)
        assertEquals(ParseSource.MANUAL, tx.parseSource)
        assertEquals(FIXED_NOW, tx.transactionTimeMs)
        assertEquals("Bread", tx.note)
    }

    @Test
    fun aiOperationsAreSerializedAndProgressIsClearedWhenTheyFinish() = runTest(dispatcher) {
        val downloadGate = CompletableDeferred<Unit>()
        val ai = FakeAiParser(
            status = AiParserStatus.DOWNLOADABLE,
            onDownload = { progress ->
                progress("Downloading Gemini Nano…")
                downloadGate.await()
                AiParserStatus.READY
            }
        )
        val vm = viewModel(ai)
        val events = collectEvents(vm)

        vm.downloadAiModel()
        advanceUntilIdle()
        assertEquals("Downloading Gemini Nano…", vm.uiState.value.syncProgressMessage)

        // A second AI operation while the download runs is rejected instead of running concurrently
        vm.reparseAllLocal()
        advanceUntilIdle()
        assertTrue(events.any { it.text == "Another Gemini Nano task is already running" })

        ai.status = AiParserStatus.READY
        downloadGate.complete(Unit)
        advanceUntilIdle()
        assertNull(vm.uiState.value.syncProgressMessage)
        assertEquals(AiParserStatus.READY, vm.uiState.value.aiStatus)
        assertTrue(events.any { it.text == "Gemini Nano is ready on device" })
    }

    @Test
    fun failuresAreReportedAndNeverLeaveTheProgressBannerStuck() = runTest(dispatcher) {
        val vm = viewModel(
            FakeAiParser(onDownload = { progress ->
                progress("Downloading Gemini Nano…")
                error("disk full")
            })
        )
        val events = collectEvents(vm)

        vm.downloadAiModel()
        advanceUntilIdle()

        assertNull(vm.uiState.value.syncProgressMessage)
        assertTrue(events.any { it.text.contains("disk full") })
    }

    @Test
    fun csvExportReadsFromTheDatabaseEvenWhenUiStateIsEmpty() = runTest(dispatcher) {
        // Simulates process death while the SAF picker was open: UI state not yet reloaded
        db.upsertTransaction(
            TransactionRecord(
                dedupKey = "k1",
                sourcePackage = "com.cib.pay",
                walletLabel = "CIB",
                amountMinor = 24_550L,
                currency = "EGP",
                merchant = "Carrefour",
                category = SpendingCategory.GROCERIES,
                transactionTimeMs = FIXED_NOW,
                parseSource = ParseSource.AI
            )
        )
        val vm = viewModel(FakeAiParser())
        val events = collectEvents(vm)
        assertTrue(vm.uiState.value.transactions.isEmpty())

        val uri = Uri.parse("content://com.wallet.shortcut.test/export.csv")
        val out = ByteArrayOutputStream()
        shadowOf(app.contentResolver).registerOutputStream(uri, out)
        vm.exportCsv(uri)
        advanceUntilIdle()

        assertTrue(events.any { it.text == "Exported 1 transaction" })
        val lines = out.toString(Charsets.UTF_8.name()).trim().lines()
        assertEquals(2, lines.size)
        assertTrue(lines[1].contains("Carrefour"))
    }

    @Test
    fun onlyTheSelectedMonthIsLoadedAndTheSelectionSurvivesProcessDeath() = runTest(dispatcher) {
        val now = YearMonth.from(Instant.ofEpochMilli(FIXED_NOW).atZone(UTC))
        val lastMonthMs = now.minusMonths(1).atDay(10).atStartOfDay(UTC).toInstant().toEpochMilli()
        db.upsertTransaction(record("this-month", FIXED_NOW, "Bakery"))
        db.upsertTransaction(record("last-month", lastMonthMs, "Pharmacy"))

        val handle = SavedStateHandle()
        val vm = viewModel(FakeAiParser(), handle)
        vm.onForeground()
        advanceUntilIdle()
        assertEquals(now, vm.uiState.value.selectedMonth)
        assertEquals(listOf("Bakery"), vm.uiState.value.transactions.map { it.merchant })
        assertEquals(2, vm.uiState.value.transactionCount)

        vm.selectMonth(now.minusMonths(1))
        advanceUntilIdle()
        assertEquals(listOf("Pharmacy"), vm.uiState.value.transactions.map { it.merchant })

        // A new ViewModel built from the saved handle (process death) restores the month.
        val restored = viewModel(FakeAiParser(), handle)
        restored.onForeground()
        advanceUntilIdle()
        assertEquals(now.minusMonths(1), restored.uiState.value.selectedMonth)
        assertEquals(listOf("Pharmacy"), restored.uiState.value.transactions.map { it.merchant })
    }

    @Test
    fun defaultCurrencyFollowsTheMostRecentTransaction() = runTest(dispatcher) {
        db.upsertTransaction(record("kwd", FIXED_NOW, "Avenues", currency = "KWD"))
        val vm = viewModel(FakeAiParser())
        vm.onForeground()
        advanceUntilIdle()
        assertEquals("KWD", vm.uiState.value.defaultCurrency)
    }

    private fun record(key: String, timeMs: Long, merchant: String, currency: String = "EGP") = TransactionRecord(
        dedupKey = key,
        sourcePackage = "com.bank",
        walletLabel = "Bank",
        amountMinor = 1_000L,
        currency = currency,
        merchant = merchant,
        category = SpendingCategory.OTHER,
        transactionTimeMs = timeMs,
        parseSource = ParseSource.HEURISTIC
    )

    private fun viewModel(
        ai: AiTransactionParser,
        handle: SavedStateHandle = SavedStateHandle()
    ) = WalletViewModel(
        app = app,
        database = db,
        syncEngine = TransactionSyncEngine(db, ai),
        savedStateHandle = handle,
        ioDispatcher = dispatcher,
        clock = { FIXED_NOW },
        zone = { UTC }
    )

    private fun TestScope.collectEvents(vm: WalletViewModel): List<WalletEvent.Message> {
        val events = mutableListOf<WalletEvent.Message>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.events.collect { if (it is WalletEvent.Message) events += it }
        }
        return events
    }

    private class FakeAiParser(
        var status: AiParserStatus = AiParserStatus.DOWNLOADABLE,
        private val onDownload: (suspend ((String) -> Unit) -> AiParserStatus)? = null
    ) : AiTransactionParser {
        override suspend fun checkStatus(): AiParserStatus = status
        override suspend fun ensureDownloaded(onProgress: (String) -> Unit): AiParserStatus =
            onDownload?.invoke(onProgress) ?: status

        override suspend fun parse(appLabel: String, title: String, body: String): AiParseOutcome =
            AiParseOutcome.Unavailable("fake")
    }

    private companion object {
        const val FIXED_NOW = 1_765_000_000_000L
        val UTC: ZoneId = ZoneOffset.UTC
    }
}
