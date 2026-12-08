package com.wallet.shortcut

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackedAppsPreferences
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.TestParseResult
import com.wallet.shortcut.ui.PreferencesScreen
import com.wallet.shortcut.ui.WalletExpressiveTheme
import com.wallet.shortcut.ui.WalletScreenActions
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

/**
 * Thin host for [PreferencesScreen]: renders [WalletViewModel.uiState], forwards user actions,
 * shows one-time [WalletEvent]s, and performs the Activity-only work (launching other apps and
 * the SAF file picker).
 */
class WalletPreferencesActivity : ComponentActivity() {

    private val viewModel: WalletViewModel by viewModels { WalletViewModel.Factory }

    private val exportCsvLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) viewModel.exportCsv(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is WalletEvent.Message -> Toast.makeText(
                                this@WalletPreferencesActivity,
                                event.text,
                                if (event.long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                viewModel.observeLiveNotifications()
            }
        }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            WalletExpressiveTheme {
                PreferencesScreen(state = state, actions = screenActions)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh discovered wallet apps and default status whenever returning from Play Store / Settings
        PaymentSettingsRouter.requestTileRefresh(this)
        PaySwitchNotificationListener.requestRebindIfEnabled(this)
        viewModel.onForeground()
    }

    private val screenActions = object : WalletScreenActions {
        override fun selectTarget(target: SwitchTarget) = viewModel.selectTarget(target)
        override fun openSelectedTarget() = this@WalletPreferencesActivity.openSelectedTarget()
        override fun openWalletApp(packageName: String) = this@WalletPreferencesActivity.openWalletApp(packageName)
        override fun toggleWalletApp(packageName: String, visible: Boolean) =
            viewModel.toggleWalletApp(packageName, visible)
        override fun openNotificationAccess() = this@WalletPreferencesActivity.openNotificationAccess()
        override fun toggleTrackedApp(packageName: String, tracked: Boolean) =
            viewModel.toggleTrackedApp(packageName, tracked)
        override fun toggleAiParser(enabled: Boolean) = viewModel.toggleAiParser(enabled)
        override fun downloadAiModel() = viewModel.downloadAiModel()
        override fun reparseAllLocal() = viewModel.reparseAllLocal()
        override fun exportCsv() = startCsvExport()
        override fun selectMonth(month: YearMonth) = viewModel.selectMonth(month)
        override fun addManualTransaction(
            merchant: String,
            amountMinor: Long,
            currency: String,
            category: SpendingCategory,
            note: String?
        ) = viewModel.addManualTransaction(merchant, amountMinor, currency, category, note)
        override fun updateTransaction(record: TransactionRecord) = viewModel.updateTransaction(record)
        override fun deleteTransaction(id: Long) = viewModel.deleteTransaction(id)
        override fun reparseTransaction(record: TransactionRecord) = viewModel.reparseTransaction(record)
        override suspend fun testParse(appLabel: String, title: String, body: String): TestParseResult =
            viewModel.testParse(appLabel, title, body)
    }

    private fun openSelectedTarget() {
        if (!PaymentSettingsRouter.launch(this, viewModel.uiState.value.selectedTarget)) {
            viewModel.showMessage(getString(R.string.msg_cannot_open_payment_settings))
        }
    }

    private fun openWalletApp(packageName: String) {
        if (!WalletDiscoveryRepository.launchWalletApp(this, packageName)) {
            viewModel.showMessage(getString(R.string.msg_cannot_open_app))
        }
    }

    private fun openNotificationAccess() {
        if (!TrackedAppsPreferences.openNotificationAccessSettings(this)) {
            viewModel.showMessage(getString(R.string.msg_cannot_open_notification_access))
        }
    }

    private fun startCsvExport() {
        if (viewModel.uiState.value.transactionCount == 0) {
            viewModel.showMessage(getString(R.string.msg_nothing_to_export))
        } else {
            exportCsvLauncher.launch("tap-to-pay-transactions-${LocalDate.now()}.csv")
        }
    }
}
