package com.wallet.shortcut

import android.app.PendingIntent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class WalletTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        startActivityAndCollapse(createLaunchPendingIntent())
    }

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

    private fun updateTileState() {
        val tile = qsTile ?: return
        val target = PaymentSettingsRouter.getSelectedTarget(this)
        val defaultWallet = WalletDiscoveryRepository.resolveDefaultWalletApp(this)
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.subtitle = defaultWallet?.label ?: getString(target.subtitleResId)
        tile.updateTile()
    }
}
