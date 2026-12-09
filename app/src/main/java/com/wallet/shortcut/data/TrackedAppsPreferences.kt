package com.wallet.shortcut.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.wallet.shortcut.AppPreferences
import com.wallet.shortcut.DiscoveredWalletApp
import com.wallet.shortcut.PaySwitchNotificationListener
import com.wallet.shortcut.WalletDiscoveryRepository
import java.util.Locale

object TrackedAppsPreferences {
    private val KEY_TRACKED_PACKAGES = stringSetPreferencesKey("tracked_notification_packages")
    private val KEY_TRACKED_INITIALIZED = booleanPreferencesKey("tracked_notification_initialized")
    private val KEY_AI_PARSER_ENABLED = booleanPreferencesKey("ai_parser_enabled")

    /** On first use, every detected wallet app is tracked. Blocking; may scan installed apps once. */
    @Synchronized
    fun getTrackedPackages(context: Context): Set<String> {
        val prefs = AppPreferences.read(context)
        if (prefs[KEY_TRACKED_INITIALIZED] != true) {
            val initialWallets = WalletDiscoveryRepository.discoverWalletApps(context)
                .map { it.packageName }
                .toSet()
            AppPreferences.edit(context) {
                it[KEY_TRACKED_PACKAGES] = initialWallets
                it[KEY_TRACKED_INITIALIZED] = true
            }
            return initialWallets
        }
        return prefs[KEY_TRACKED_PACKAGES].orEmpty()
    }

    /** Blocking write; call off the main thread. */
    @Synchronized
    fun setPackageTracked(context: Context, packageName: String, tracked: Boolean) {
        val current = getTrackedPackages(context).toMutableSet()
        if (tracked) {
            current.add(packageName)
        } else {
            current.remove(packageName)
        }
        AppPreferences.edit(context) {
            it[KEY_TRACKED_PACKAGES] = current
            it[KEY_TRACKED_INITIALIZED] = true
        }
    }

    fun isAiParserEnabled(context: Context): Boolean = AppPreferences.read(context)[KEY_AI_PARSER_ENABLED] ?: true

    /** Blocking write; call off the main thread. */
    fun setAiParserEnabled(context: Context, enabled: Boolean) {
        AppPreferences.edit(context) { it[KEY_AI_PARSER_ENABLED] = enabled }
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull() ?: return false
        val expected = ComponentName(context, PaySwitchNotificationListener::class.java)
        return flat.split(':').any { token ->
            val parsed = ComponentName.unflattenFromString(token)
            parsed == expected ||
                (
                    parsed?.packageName == expected.packageName &&
                        parsed.className == expected.className
                    )
        }
    }

    /** Returns false when no Settings screen could be opened, so the caller can tell the user. */
    fun openNotificationAccessSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    fun loadTrackableApps(context: Context): List<TrackableAppOption> =
        loadTrackableApps(context, WalletDiscoveryRepository.discoverWalletApps(context))

    /** Reuses an already-discovered wallet list instead of scanning NFC services again. */
    fun loadTrackableApps(context: Context, walletApps: List<DiscoveredWalletApp>): List<TrackableAppOption> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val tracked = getTrackedPackages(context)
        val detectedWallets = walletApps.map { it.packageName }.toSet()

        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val flags = PackageManager.ResolveInfoFlags.of(0)
        val resolveInfos = runCatching {
            pm.queryIntentActivities(launchIntent, flags)
        }.getOrDefault(emptyList())

        val byPkg = LinkedHashMap<String, TrackableAppOption>()
        resolveInfos
            .filter { it.activityInfo?.packageName.let { pkg -> pkg != null && pkg != selfPkg } }
            .distinctBy { it.activityInfo.packageName }
            .forEach { info ->
                val pkg = info.activityInfo.packageName
                val label = runCatching {
                    info.loadLabel(pm).toString().ifBlank { pkg }
                }.getOrDefault(pkg)
                byPkg[pkg] = TrackableAppOption(
                    packageName = pkg,
                    label = label,
                    isDetectedWallet = pkg in detectedWallets,
                    isTracked = pkg in tracked
                )
            }

        // Ensure detected wallet apps are included even if not in launcher query
        for (wallet in walletApps) {
            if (wallet.packageName !in byPkg) {
                byPkg[wallet.packageName] = TrackableAppOption(
                    packageName = wallet.packageName,
                    label = wallet.label,
                    isDetectedWallet = true,
                    isTracked = wallet.packageName in tracked
                )
            }
        }

        return byPkg.values.sortedWith(
            compareByDescending<TrackableAppOption> { it.isDetectedWallet }
                .thenByDescending { it.isTracked }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }
}
