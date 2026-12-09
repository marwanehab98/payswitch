package com.wallet.shortcut

import android.app.PendingIntent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.VisibleForTesting
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quick Settings tile. Wallet discovery (PackageManager + NFC IPC) never runs on the main thread:
 * the tile is drawn from the last known state and refreshed from a background lookup, and a tap
 * resolves its target in the background before collapsing the shade.
 */
class WalletTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        render(lastSubtitle)
        scope.launch {
            val subtitle = withContext(backgroundDispatcher) { resolveSubtitle() }
            lastSubtitle = subtitle
            render(subtitle)
        }
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val pendingIntent = withContext(backgroundDispatcher) { createLaunchPendingIntent() }
            // Wallet and Settings screens are not shown over the keyguard: unlock first, then launch,
            // instead of collapsing the shade onto a lock screen that hides the opened app.
            if (isLocked) {
                unlockAndRun { startActivityAndCollapse(pendingIntent) }
            } else {
                startActivityAndCollapse(pendingIntent)
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** Blocking: resolves the default wallet. Call from a background thread. */
    internal fun createLaunchPendingIntent(): PendingIntent {
        val defaultWallet = WalletDiscoveryRepository.resolveDefaultWalletApp(this)
        val intent = defaultWallet?.let {
            WalletDiscoveryRepository.buildLaunchIntent(this, it.packageName)
        } ?: PaymentSettingsRouter.buildBestIntent(this)

        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** Blocking: the default wallet's name, else the selected destination. Call from a background thread. */
    private fun resolveSubtitle(): String = WalletDiscoveryRepository.resolveDefaultWalletApp(this)?.label
        ?: getString(PaymentSettingsRouter.getSelectedTarget(this).subtitleResId)

    /** Main thread only; does no I/O. A null [subtitle] keeps whatever the tile already shows. */
    private fun render(subtitle: String?) {
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        subtitle?.let { tile.subtitle = it }
        tile.updateTile()
    }

    internal companion object {
        /** Last resolved subtitle, shown immediately while a fresh one is resolved in the background. */
        @Volatile
        private var lastSubtitle: String? = null

        @VisibleForTesting
        @Volatile
        internal var backgroundDispatcher: CoroutineDispatcher = AppDispatchers.io

        @VisibleForTesting
        internal fun resetForTests() {
            lastSubtitle = null
            backgroundDispatcher = AppDispatchers.io
        }
    }
}
