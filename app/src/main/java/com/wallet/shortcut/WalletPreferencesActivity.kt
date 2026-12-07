package com.wallet.shortcut

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.PaySwitchDatabase
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackableAppOption
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.TransactionSyncEngine
import com.wallet.shortcut.ui.PreferencesScreen
import com.wallet.shortcut.ui.WalletExpressiveTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WalletPreferencesActivity : ComponentActivity() {
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var database: PaySwitchDatabase
    private lateinit var syncEngine: TransactionSyncEngine

    private var walletAppsState = mutableStateOf<List<DiscoveredWalletApp>>(emptyList())
    private var transactionsState = mutableStateOf<List<TransactionRecord>>(emptyList())
    private var rawNotificationsState = mutableStateOf<List<RawNotificationRecord>>(emptyList())
    private var trackableAppsState = mutableStateOf<List<TrackableAppOption>>(emptyList())
    private var notificationAccessState = mutableStateOf(false)
    private var aiStatusState = mutableStateOf(AiParserStatus.CHECKING)
    private var aiStatusDetailState = mutableStateOf<String?>(null)
    private var aiParserEnabledState = mutableStateOf(true)
    private var syncProgressState = mutableStateOf<String?>(null)

    private var isSyncing = false

    private val exportCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val snapshot = transactionsState.value
        activityScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val csv = PaySwitchDatabase.exportTransactionsToCsv(snapshot)
                    contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { writer ->
                        writer.write(csv)
                    } ?: error("Unable to open output stream")
                }
            }
            if (result.isSuccess) {
                Toast.makeText(
                    this@WalletPreferencesActivity,
                    "Exported ${snapshot.size} transactions",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this@WalletPreferencesActivity,
                    "Export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        database = PaySwitchDatabase.getInstance(this)
        syncEngine = TransactionSyncEngine(database)

        val initialTarget = PaymentSettingsRouter.getSelectedTarget(this)
        walletAppsState.value = WalletDiscoveryRepository.discoverWalletApps(this)
        notificationAccessState.value = TrackedAppsPreferences.isNotificationAccessEnabled(this)
        aiParserEnabledState.value = TrackedAppsPreferences.isAiParserEnabled(this)

        setContent {
            var selectedTarget by remember { mutableStateOf(initialTarget) }
            val walletApps by walletAppsState
            val transactions by transactionsState
            val rawNotifications by rawNotificationsState
            val trackableApps by trackableAppsState
            val notificationAccessEnabled by notificationAccessState
            val aiStatus by aiStatusState
            val aiStatusDetail by aiStatusDetailState
            val aiParserEnabled by aiParserEnabledState
            val syncProgressMessage by syncProgressState

            WalletExpressiveTheme {
                PreferencesScreen(
                    selectedTarget = selectedTarget,
                    walletApps = walletApps,
                    onSelectTarget = { target ->
                        selectedTarget = target
                        PaymentSettingsRouter.setSelectedTarget(this, target)
                    },
                    onOpenNow = {
                        PaymentSettingsRouter.launch(this, selectedTarget)
                    },
                    onOpenWalletApp = { packageName ->
                        WalletDiscoveryRepository.launchWalletApp(this, packageName)
                    },
                    onToggleWalletApp = { packageName, visible ->
                        WalletDiscoveryRepository.setAppVisible(this, packageName, visible)
                        walletAppsState.value = walletAppsState.value.map { app ->
                            if (app.packageName == packageName) app.copy(isVisible = visible) else app
                        }
                    },
                    transactions = transactions,
                    rawNotifications = rawNotifications,
                    trackableApps = trackableApps,
                    notificationAccessEnabled = notificationAccessEnabled,
                    aiStatus = aiStatus,
                    aiStatusDetail = aiStatusDetail,
                    aiParserEnabled = aiParserEnabled,
                    syncProgressMessage = syncProgressMessage,
                    onOpenNotificationAccess = {
                        TrackedAppsPreferences.openNotificationAccessSettings(this)
                    },
                    onToggleTrackedApp = { packageName, tracked ->
                        TrackedAppsPreferences.setPackageTracked(this, packageName, tracked)
                        trackableAppsState.value = trackableAppsState.value.map { app ->
                            if (app.packageName == packageName) app.copy(isTracked = tracked) else app
                        }
                    },
                    onToggleAiParser = { enabled ->
                        TrackedAppsPreferences.setAiParserEnabled(this, enabled)
                        aiParserEnabledState.value = enabled
                        activityScope.launch {
                            aiStatusState.value = withContext(Dispatchers.IO) {
                                syncEngine.checkAiStatus(this@WalletPreferencesActivity)
                            }
                            aiStatusDetailState.value = syncEngine.lastAiStatusDetail
                            if (enabled && aiStatusState.value == AiParserStatus.READY) {
                                triggerForegroundSync()
                            }
                        }
                    },
                    onDownloadAiModel = {
                        startAiModelDownload()
                    },
                    onReparseAllLocal = {
                        reparseAllLocalTransactions()
                    },
                    onExportCsv = {
                        if (transactionsState.value.isEmpty()) {
                            Toast.makeText(this, "No transactions to export yet", Toast.LENGTH_SHORT).show()
                        } else {
                            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                            exportCsvLauncher.launch("tap-and-pay-transactions-$stamp.csv")
                        }
                    },
                    onAddManualTransaction = { merchant, amountMinor, currency, category, note ->
                        addManualTransaction(merchant, amountMinor, currency, category, note)
                    },
                    onUpdateTransaction = { updated ->
                        activityScope.launch {
                            withContext(Dispatchers.IO) {
                                database.updateTransaction(updated)
                            }
                            reloadDatabaseState()
                        }
                    },
                    onDeleteTransaction = { id ->
                        activityScope.launch {
                            withContext(Dispatchers.IO) {
                                database.deleteTransaction(id)
                            }
                            reloadDatabaseState()
                        }
                    },
                    onReparseTransaction = { tx ->
                        activityScope.launch {
                            syncProgressState.value = "Re-parsing with Gemini Nano…"
                            val upgraded = withContext(Dispatchers.IO) {
                                syncEngine.reparseSingleTransaction(this@WalletPreferencesActivity, tx)
                            }
                            syncProgressState.value = null
                            reloadDatabaseState()
                            val msg = if (upgraded != null) {
                                "Updated with Gemini Nano"
                            } else {
                                "Gemini Nano could not improve this alert"
                            }
                            Toast.makeText(this@WalletPreferencesActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onTestParse = { appLabel, title, body ->
                        withContext(Dispatchers.IO) {
                            syncEngine.testParse(this@WalletPreferencesActivity, appLabel, title, body)
                        }
                    }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh discovered wallet apps and default status whenever returning from Play Store / Settings
        walletAppsState.value = WalletDiscoveryRepository.discoverWalletApps(this)
        PaymentSettingsRouter.requestTileRefresh(this)
        PaySwitchNotificationListener.requestRebindIfEnabled(this)

        notificationAccessState.value = TrackedAppsPreferences.isNotificationAccessEnabled(this)
        aiParserEnabledState.value = TrackedAppsPreferences.isAiParserEnabled(this)

        refreshLocalData()
        triggerForegroundSync()
    }

    override fun onDestroy() {
        activityScope.cancel()
        if (::syncEngine.isInitialized) {
            syncEngine.close()
        }
        super.onDestroy()
    }

    private fun refreshLocalData() {
        activityScope.launch {
            val (txs, raws, apps) = withContext(Dispatchers.IO) {
                Triple(
                    database.getAllTransactions(),
                    database.getRecentRawNotifications(limit = 40),
                    TrackedAppsPreferences.loadTrackableApps(this@WalletPreferencesActivity)
                )
            }
            transactionsState.value = txs
            rawNotificationsState.value = raws
            trackableAppsState.value = apps
        }
    }

    private suspend fun reloadDatabaseState() {
        val (txs, raws) = withContext(Dispatchers.IO) {
            database.getAllTransactions() to database.getRecentRawNotifications(limit = 40)
        }
        transactionsState.value = txs
        rawNotificationsState.value = raws
    }

    private fun triggerForegroundSync() {
        if (isSyncing) return
        isSyncing = true
        activityScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    syncEngine.syncPendingNotifications(this@WalletPreferencesActivity) { processed, total ->
                        activityScope.launch {
                            syncProgressState.value = "Parsing notifications ($processed/$total)…"
                        }
                    }
                }
                aiStatusState.value = result.aiStatus
                aiStatusDetailState.value = result.aiStatusDetail
                syncProgressState.value = null
                reloadDatabaseState()
            } finally {
                syncProgressState.value = null
                isSyncing = false
            }
        }
    }

    private fun startAiModelDownload() {
        activityScope.launch {
            aiStatusState.value = AiParserStatus.DOWNLOADING
            syncProgressState.value = "Requesting Gemini Nano download via AICore…"
            val status = withContext(Dispatchers.IO) {
                syncEngine.requestAiDownload(this@WalletPreferencesActivity) { progressText ->
                    activityScope.launch {
                        syncProgressState.value = progressText
                    }
                }
            }
            aiStatusState.value = status
            aiStatusDetailState.value = syncEngine.lastAiStatusDetail
            syncProgressState.value = null
            if (status == AiParserStatus.READY) {
                Toast.makeText(
                    this@WalletPreferencesActivity,
                    "Gemini Nano is ready on device",
                    Toast.LENGTH_SHORT
                ).show()
                triggerForegroundSync()
            } else {
                Toast.makeText(
                    this@WalletPreferencesActivity,
                    status.summary,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun reparseAllLocalTransactions() {
        activityScope.launch {
            syncProgressState.value = "Re-parsing local transactions with Gemini Nano…"
            val upgraded = withContext(Dispatchers.IO) {
                syncEngine.reparseHeuristicTransactions(this@WalletPreferencesActivity) { processed, total ->
                    activityScope.launch {
                        syncProgressState.value = "Re-parsing with Gemini Nano ($processed/$total)…"
                    }
                }
            }
            syncProgressState.value = null
            reloadDatabaseState()
            val message = when (upgraded) {
                0 -> "No local transactions needed upgrading"
                1 -> "Upgraded 1 transaction with Gemini Nano"
                else -> "Upgraded $upgraded transactions with Gemini Nano"
            }
            Toast.makeText(this@WalletPreferencesActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun addManualTransaction(
        merchant: String,
        amountMinor: Long,
        currency: String,
        category: SpendingCategory,
        note: String?
    ) {
        val nowMs = System.currentTimeMillis()
        val record = TransactionRecord(
            dedupKey = "manual-${UUID.randomUUID()}",
            sourcePackage = packageName,
            walletLabel = "Manual",
            amountMinor = amountMinor,
            currency = currency,
            merchant = merchant,
            category = category,
            transactionTimeMs = nowMs,
            parseSource = ParseSource.MANUAL,
            note = note
        )
        activityScope.launch {
            withContext(Dispatchers.IO) {
                database.upsertTransaction(record)
            }
            reloadDatabaseState()
        }
    }
}
