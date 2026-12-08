package com.wallet.shortcut.ui

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import com.wallet.shortcut.DiscoveredWalletApp
import com.wallet.shortcut.SwitchTarget
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackableAppOption
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.TestParseResult
import java.time.YearMonth

/** Everything [PreferencesScreen] renders. Produced by `WalletViewModel`; never mutated in place. */
@Immutable
data class WalletUiState(
    val selectedTarget: SwitchTarget = SwitchTarget.NFC_PAYMENTS,
    val walletApps: List<DiscoveredWalletApp> = emptyList(),
    /** Transactions of [selectedMonth] only, newest first. */
    val transactions: List<TransactionRecord> = emptyList(),
    val selectedMonth: YearMonth = YearMonth.now(),
    /** All stored transactions, across every month. */
    val transactionCount: Int = 0,
    /** Currency shown when there is nothing to total, and preselected for manual entries. */
    val defaultCurrency: String = DEFAULT_CURRENCY,
    val rawNotifications: List<RawNotificationRecord> = emptyList(),
    val trackableApps: List<TrackableAppOption> = emptyList(),
    val notificationAccessEnabled: Boolean = false,
    val aiStatus: AiParserStatus = AiParserStatus.CHECKING,
    val aiStatusDetail: String? = null,
    val aiParserEnabled: Boolean = true,
    val syncProgressMessage: String? = null,
    val heuristicCount: Int = 0
) {
    companion object {
        const val DEFAULT_CURRENCY = "EGP"
    }
}

/**
 * User intents raised by [PreferencesScreen]. Every method has a no-op default so previews and
 * tests implement only what they observe.
 */
@Stable
interface WalletScreenActions {
    fun selectTarget(target: SwitchTarget) {}
    fun openSelectedTarget() {}
    fun openWalletApp(packageName: String) {}
    fun toggleWalletApp(packageName: String, visible: Boolean) {}
    fun openNotificationAccess() {}
    fun toggleTrackedApp(packageName: String, tracked: Boolean) {}
    fun toggleAiParser(enabled: Boolean) {}
    fun downloadAiModel() {}
    fun reparseAllLocal() {}
    fun exportCsv() {}
    fun selectMonth(month: YearMonth) {}
    fun addManualTransaction(
        merchant: String,
        amountMinor: Long,
        currency: String,
        category: SpendingCategory,
        note: String?
    ) {}
    fun updateTransaction(record: TransactionRecord) {}
    fun deleteTransaction(id: Long) {}
    fun reparseTransaction(record: TransactionRecord) {}
    suspend fun testParse(appLabel: String, title: String, body: String): TestParseResult =
        TestParseResult(
            candidate = ParsedTransactionCandidate(isTransaction = false),
            source = ParseSource.HEURISTIC,
            diagnostic = "Not connected"
        )
}
