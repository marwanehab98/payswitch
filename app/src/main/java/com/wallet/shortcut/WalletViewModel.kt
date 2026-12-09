package com.wallet.shortcut

import android.app.Application
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackableAppOption
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.TestParseResult
import com.wallet.shortcut.parser.TransactionSyncEngine
import com.wallet.shortcut.ui.WalletUiState
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.Currency
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** One-time UI effects; delivered once even across configuration changes. */
sealed interface WalletEvent {
    data class Message(val text: String, val long: Boolean = false) : WalletEvent
}

/**
 * Owns screen state and all database / AI work for [WalletPreferencesActivity].
 *
 * Long-running AI operations (sync, model download, re-parse) are serialized through a single
 * [Mutex] so they never run concurrently against the one on-device model, and the progress banner
 * is always cleared in `finally`. Because the ViewModel outlives configuration changes, an
 * in-flight sync is not cancelled by rotation.
 */
class WalletViewModel(
    private val app: Application,
    private val database: PaySwitchDatabase,
    private val syncEngine: TransactionSyncEngine,
    private val savedStateHandle: SavedStateHandle,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        WalletUiState(
            // Restored after process death; defaults to the current month.
            selectedMonth = savedStateHandle.get<String>(KEY_SELECTED_MONTH)
                ?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
                ?: YearMonth.from(Instant.ofEpochMilli(clock()).atZone(zone()))
        )
    )
    val uiState: StateFlow<WalletUiState> = _uiState.asStateFlow()

    private val _events = Channel<WalletEvent>(Channel.BUFFERED)
    val events: Flow<WalletEvent> = _events.receiveAsFlow()

    private val aiWorkMutex = Mutex()

    /**
     * Stored settings, read off the main thread (the first read of a process loads DataStore from
     * disk). Cancelled if the user changes one of them first, so it never overwrites their choice.
     */
    private val settingsLoad: Job = viewModelScope.launch {
        val settings = runCatchingCancellable {
            withContext(ioDispatcher) {
                PaymentSettingsRouter.getSelectedTarget(app) to TrackedAppsPreferences.isAiParserEnabled(app)
            }
        }.getOrNull() ?: return@launch
        _uiState.update { it.copy(selectedTarget = settings.first, aiParserEnabled = settings.second) }
    }

    init {
        viewModelScope.launch(ioDispatcher) { syncEngine.warmUp() }
    }

    /** Called whenever the screen returns to the foreground (e.g. back from Settings / Play Store). */
    fun onForeground() {
        launchSafely {
            refreshEnvironment()
            reloadDatabaseState()
        }
        triggerSync()
    }

    /**
     * Re-syncs whenever the notification listener queues a new alert while this screen is visible.
     * Collect from a lifecycle-aware scope (e.g. `repeatOnLifecycle(STARTED)`).
     */
    @OptIn(FlowPreview::class)
    suspend fun observeLiveNotifications() {
        database.rawNotificationInserts
            .debounce(LIVE_SYNC_DEBOUNCE_MS)
            .collect { triggerSync() }
    }

    /** Shows another month in the Activity tab; only that month's rows are loaded. */
    fun selectMonth(month: YearMonth) {
        if (month == _uiState.value.selectedMonth) return
        savedStateHandle[KEY_SELECTED_MONTH] = month.toString()
        _uiState.update { it.copy(selectedMonth = month) }
        launchSafely { reloadDatabaseState() }
    }

    fun selectTarget(target: SwitchTarget) {
        settingsLoad.cancel()
        _uiState.update { it.copy(selectedTarget = target) }
        launchSafely { withContext(ioDispatcher) { PaymentSettingsRouter.setSelectedTarget(app, target) } }
    }

    fun toggleWalletApp(packageName: String, visible: Boolean) {
        launchSafely { withContext(ioDispatcher) { WalletDiscoveryRepository.setAppVisible(app, packageName, visible) } }
        _uiState.update { state ->
            state.copy(
                walletApps = state.walletApps.map { appInfo ->
                    if (appInfo.packageName == packageName) appInfo.copy(isVisible = visible) else appInfo
                }
            )
        }
    }

    fun toggleTrackedApp(packageName: String, tracked: Boolean) {
        _uiState.update { state ->
            state.copy(
                trackableApps = state.trackableApps.map { option ->
                    if (option.packageName == packageName) option.copy(isTracked = tracked) else option
                }
            )
        }
        launchSafely {
            withContext(ioDispatcher) {
                TrackedAppsPreferences.setPackageTracked(app, packageName, tracked)
            }
        }
    }

    fun toggleAiParser(enabled: Boolean) {
        settingsLoad.cancel()
        _uiState.update { it.copy(aiParserEnabled = enabled) }
        launchSafely {
            val status = withContext(ioDispatcher) {
                TrackedAppsPreferences.setAiParserEnabled(app, enabled)
                syncEngine.checkAiStatus(app)
            }
            _uiState.update { it.copy(aiStatus = status, aiStatusDetail = syncEngine.lastAiStatusDetail) }
            if (enabled && status == AiParserStatus.READY) triggerSync()
        }
    }

    fun triggerSync() {
        viewModelScope.launch {
            runExclusiveAiWork(busyMessage = null) {
                val result = withContext(ioDispatcher) {
                    syncEngine.syncPendingNotifications(app) { processed, total ->
                        setProgress(app.getString(R.string.msg_parsing_progress, processed, total))
                    }
                }
                _uiState.update {
                    it.copy(aiStatus = result.aiStatus, aiStatusDetail = result.aiStatusDetail)
                }
                // Always reload: the raw-notification list changes even when nothing was parsed.
                reloadDatabaseState()
            }
        }
    }

    fun downloadAiModel() {
        viewModelScope.launch {
            val status = runExclusiveAiWork(busyMessage = app.getString(R.string.msg_ai_busy)) {
                _uiState.update { it.copy(aiStatus = AiParserStatus.DOWNLOADING) }
                setProgress(app.getString(R.string.msg_requesting_download))
                val status = withContext(ioDispatcher) {
                    syncEngine.requestAiDownload(app) { progressText -> setProgress(progressText) }
                }
                _uiState.update { it.copy(aiStatus = status, aiStatusDetail = syncEngine.lastAiStatusDetail) }
                status
            } ?: return@launch
            if (status == AiParserStatus.READY) {
                emit(app.getString(R.string.msg_gemini_ready))
                triggerSync()
            } else {
                emit(app.getString(status.summaryRes))
            }
        }
    }

    fun reparseAllLocal() {
        viewModelScope.launch {
            val upgraded = runExclusiveAiWork(busyMessage = app.getString(R.string.msg_ai_busy)) {
                setProgress(app.getString(R.string.msg_reparsing_all))
                val count = withContext(ioDispatcher) {
                    syncEngine.reparseHeuristicTransactions(app) { processed, total ->
                        setProgress(app.getString(R.string.msg_reparsing_progress, processed, total))
                    }
                }
                reloadDatabaseState()
                count
            } ?: return@launch
            emit(
                when (upgraded) {
                    0 -> app.getString(R.string.msg_nothing_to_upgrade)
                    else -> app.resources.getQuantityString(R.plurals.msg_upgraded_count, upgraded, upgraded)
                }
            )
        }
    }

    fun reparseTransaction(tx: TransactionRecord) {
        viewModelScope.launch {
            val outcome = runExclusiveAiWork(busyMessage = app.getString(R.string.msg_ai_busy)) {
                setProgress(app.getString(R.string.msg_reparsing_one))
                val updated = withContext(ioDispatcher) { syncEngine.reparseSingleTransaction(app, tx) }
                reloadDatabaseState()
                updated != null
            } ?: return@launch
            emit(app.getString(if (outcome) R.string.msg_updated_with_gemini else R.string.msg_gemini_no_improvement))
        }
    }

    fun addManualTransaction(merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) {
        val record = TransactionRecord(
            dedupKey = "manual-${UUID.randomUUID()}",
            sourcePackage = app.packageName,
            walletLabel = "Manual",
            amountMinor = amountMinor,
            currency = currency,
            merchant = merchant,
            category = category,
            transactionTimeMs = clock(),
            parseSource = ParseSource.MANUAL,
            note = note
        )
        launchSafely {
            withContext(ioDispatcher) { database.upsertTransaction(record) }
            reloadDatabaseState()
        }
    }

    fun updateTransaction(updated: TransactionRecord) {
        launchSafely {
            withContext(ioDispatcher) { database.updateTransaction(updated) }
            reloadDatabaseState()
        }
    }

    fun deleteTransaction(id: Long) {
        launchSafely {
            withContext(ioDispatcher) { database.deleteTransaction(id) }
            reloadDatabaseState()
        }
    }

    suspend fun testParse(appLabel: String, title: String, body: String): TestParseResult =
        withContext(ioDispatcher) { syncEngine.testParse(app, appLabel, title, body) }

    /**
     * Writes all transactions to [uri]. Rows are read from the database at export time, so the
     * result is correct even if the process was recreated while the file picker was open.
     */
    fun exportCsv(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(ioDispatcher) {
                runCatchingCancellable {
                    val snapshot = database.getAllTransactions()
                    val csv = PaySwitchDatabase.exportTransactionsToCsv(snapshot)
                    app.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        writer.write(csv)
                    } ?: error("Unable to open output stream")
                    snapshot.size
                }
            }
            result.fold(
                onSuccess = { count -> emit(app.resources.getQuantityString(R.plurals.msg_exported_count, count, count)) },
                onFailure = { error ->
                    val reason = error.message ?: app.getString(R.string.msg_unknown_error)
                    emit(app.getString(R.string.msg_export_failed, reason), long = true)
                }
            )
        }
    }

    fun showMessage(text: String) {
        viewModelScope.launch { emit(text) }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here; in-flight AI calls observe the cancellation.
        syncEngine.close()
    }

    private suspend fun refreshEnvironment() {
        val env = withContext(ioDispatcher) {
            val walletApps = WalletDiscoveryRepository.discoverWalletApps(app)
            Environment(
                walletApps = walletApps,
                trackableApps = TrackedAppsPreferences.loadTrackableApps(app, walletApps),
                notificationAccessEnabled = TrackedAppsPreferences.isNotificationAccessEnabled(app),
                aiParserEnabled = TrackedAppsPreferences.isAiParserEnabled(app)
            )
        }
        _uiState.update {
            it.copy(
                walletApps = env.walletApps,
                trackableApps = env.trackableApps,
                notificationAccessEnabled = env.notificationAccessEnabled,
                aiParserEnabled = env.aiParserEnabled
            )
        }
    }

    private suspend fun reloadDatabaseState() {
        val month = _uiState.value.selectedMonth
        val snapshot = withContext(ioDispatcher) {
            val tz = zone()
            DatabaseSnapshot(
                month = month,
                transactions = database.getTransactionsBetween(
                    startMs = month.atDay(1).atStartOfDay(tz).toInstant().toEpochMilli(),
                    endMsExclusive = month.plusMonths(1).atDay(1).atStartOfDay(tz).toInstant().toEpochMilli()
                ),
                transactionCount = database.countTransactions(),
                defaultCurrency = database.getMostRecentCurrency() ?: localeCurrency(),
                rawNotifications = database.getRecentRawNotifications(limit = RECENT_RAW_LIMIT),
                heuristicCount = database.countReparseableHeuristicTransactions()
            )
        }
        _uiState.update {
            // A newer month selection wins; its own reload will publish the rows.
            if (it.selectedMonth != snapshot.month) {
                it.copy(
                    transactionCount = snapshot.transactionCount,
                    defaultCurrency = snapshot.defaultCurrency,
                    rawNotifications = snapshot.rawNotifications,
                    heuristicCount = snapshot.heuristicCount
                )
            } else {
                it.copy(
                    transactions = snapshot.transactions,
                    transactionCount = snapshot.transactionCount,
                    defaultCurrency = snapshot.defaultCurrency,
                    rawNotifications = snapshot.rawNotifications,
                    heuristicCount = snapshot.heuristicCount
                )
            }
        }
    }

    private fun localeCurrency(): String = runCatching { Currency.getInstance(Locale.getDefault()).currencyCode }.getOrNull()
        ?: WalletUiState.DEFAULT_CURRENCY

    private data class DatabaseSnapshot(
        val month: YearMonth,
        val transactions: List<TransactionRecord>,
        val transactionCount: Int,
        val defaultCurrency: String,
        val rawNotifications: List<RawNotificationRecord>,
        val heuristicCount: Int
    )

    /**
     * Runs [block] only if no other AI operation is active. Returns null when skipped or when the
     * block failed (the failure is reported as a message). The progress banner is always cleared.
     */
    private suspend fun <T> runExclusiveAiWork(busyMessage: String?, block: suspend () -> T): T? {
        if (!aiWorkMutex.tryLock()) {
            busyMessage?.let { emit(it) }
            return null
        }
        return try {
            runCatchingCancellable { block() }.getOrElse { t ->
                emitFailure(t)
                null
            }
        } finally {
            setProgress(null)
            aiWorkMutex.unlock()
        }
    }

    private fun launchSafely(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatchingCancellable { block() }.onFailure { emitFailure(it) }
        }
    }

    private suspend fun emitFailure(t: Throwable) {
        emit(app.getString(R.string.msg_something_went_wrong, t.message ?: t::class.java.simpleName), long = true)
    }

    /** Thread-safe: may be called from IO-thread progress callbacks. */
    private fun setProgress(message: String?) {
        _uiState.update { it.copy(syncProgressMessage = message) }
    }

    private suspend fun emit(text: String, long: Boolean = false) {
        _events.send(WalletEvent.Message(text, long))
    }

    private data class Environment(
        val walletApps: List<DiscoveredWalletApp>,
        val trackableApps: List<TrackableAppOption>,
        val notificationAccessEnabled: Boolean,
        val aiParserEnabled: Boolean
    )

    companion object {
        private const val RECENT_RAW_LIMIT = 40
        private const val KEY_SELECTED_MONTH = "selected_month"
        private const val LIVE_SYNC_DEBOUNCE_MS = 500L

        val Factory = viewModelFactory {
            initializer {
                val application = checkNotNull(this[APPLICATION_KEY])
                val database = PaySwitchDatabase.getInstance(application)
                WalletViewModel(
                    app = application,
                    database = database,
                    syncEngine = TransactionSyncEngine(database),
                    savedStateHandle = createSavedStateHandle()
                )
            }
        }
    }
}
