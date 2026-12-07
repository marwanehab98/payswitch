package com.wallet.shortcut

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.wallet.shortcut.ui.PreferencesScreen
import com.wallet.shortcut.ui.WalletExpressiveTheme

class WalletPreferencesActivity : ComponentActivity() {
    private var walletAppsState = mutableStateOf<List<DiscoveredWalletApp>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val initialTarget = PaymentSettingsRouter.getSelectedTarget(this)
        walletAppsState.value = WalletDiscoveryRepository.discoverWalletApps(this)

        setContent {
            var selectedTarget by remember { mutableStateOf(initialTarget) }
            val walletApps by walletAppsState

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
    }
}
