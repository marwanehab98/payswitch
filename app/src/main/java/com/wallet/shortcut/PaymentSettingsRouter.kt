package com.wallet.shortcut

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.quicksettings.TileService
import androidx.datastore.preferences.core.stringPreferencesKey

enum class SwitchTarget(
    val prefValue: String,
    val action: String,
    val subtitleResId: Int
) {
    NFC_PAYMENTS(
        prefValue = "nfc_payments",
        action = Settings.ACTION_NFC_PAYMENT_SETTINGS,
        subtitleResId = R.string.tile_subtitle_nfc
    ),
    DEFAULT_APPS(
        prefValue = "default_apps",
        action = Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
        subtitleResId = R.string.tile_subtitle_defaults
    );

    fun alternate(): SwitchTarget = when (this) {
        NFC_PAYMENTS -> DEFAULT_APPS
        DEFAULT_APPS -> NFC_PAYMENTS
    }

    companion object {
        fun fromValue(value: String?): SwitchTarget? =
            entries.firstOrNull { it.prefValue == value }
    }
}

object PaymentSettingsRouter {
    const val EXTRA_TARGET = "com.wallet.shortcut.EXTRA_TARGET"
    const val GOOGLE_WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"

    private val KEY_TARGET = stringPreferencesKey("selected_target")

    fun getSelectedTarget(context: Context): SwitchTarget {
        val raw = AppPreferences.read(context)[KEY_TARGET]
        return SwitchTarget.fromValue(raw) ?: SwitchTarget.NFC_PAYMENTS
    }

    /** Blocking write; call off the main thread. */
    fun setSelectedTarget(context: Context, target: SwitchTarget) {
        AppPreferences.edit(context) { it[KEY_TARGET] = target.prefValue }

        requestTileRefresh(context)
    }

    fun requestTileRefresh(context: Context) {
        runCatching {
            TileService.requestListeningState(
                context.applicationContext,
                ComponentName(context.applicationContext, WalletTileService::class.java)
            )
        }
    }

    fun buildCandidateIntents(
        preferredTarget: SwitchTarget
    ): List<Intent> {
        val actions = listOf(
            preferredTarget.action,
            preferredTarget.alternate().action,
            Settings.ACTION_NFC_SETTINGS,
            Settings.ACTION_SETTINGS
        )
        return actions.map { action ->
            Intent(action).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
        }
    }

    fun buildBestIntent(
        context: Context,
        preferredTarget: SwitchTarget = getSelectedTarget(context)
    ): Intent {
        val pm = context.packageManager
        val candidates = buildCandidateIntents(preferredTarget)
        for (intent in candidates) {
            if (pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                return intent
            }
        }
        return candidates.first()
    }

    fun launch(
        context: Context,
        preferredTarget: SwitchTarget = getSelectedTarget(context)
    ): Boolean {
        val candidates = buildCandidateIntents(preferredTarget)
        for (intent in candidates) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Continue to next fallback action
            }
        }
        return false
    }

    fun handleTrampoline(activity: Activity) {
        val overrideTarget = SwitchTarget.fromValue(activity.intent?.getStringExtra(EXTRA_TARGET))
        launch(activity, overrideTarget ?: getSelectedTarget(activity))
        activity.finish()
        activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0)
        activity.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    fun getGoogleWalletLaunchIntent(context: Context): Intent? {
        return context.packageManager
            .getLaunchIntentForPackage(GOOGLE_WALLET_PACKAGE)
            ?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }

    fun isGoogleWalletInstalled(context: Context): Boolean =
        getGoogleWalletLaunchIntent(context) != null

    fun launchGoogleWallet(context: Context): Boolean {
        val intent = getGoogleWalletLaunchIntent(context) ?: return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
