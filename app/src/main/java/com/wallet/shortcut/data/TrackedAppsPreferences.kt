package com.wallet.shortcut.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import com.wallet.shortcut.PaySwitchNotificationListener
import com.wallet.shortcut.WalletDiscoveryRepository

object TrackedAppsPreferences {
    private const val PREFS_NAME = "wallet_shortcut_prefs"
    private const val KEY_TRACKED_PACKAGES = "tracked_notification_packages"
    private const val KEY_TRACKED_INITIALIZED = "tracked_notification_initialized"
    private const val KEY_AI_PARSER_ENABLED = "ai_parser_enabled"

    fun getTrackedPackages(context: Context): Set<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_TRACKED_INITIALIZED, false)) {
            val initialWallets = WalletDiscoveryRepository.discoverWalletApps(context)
                .map { it.packageName }
                .toSet()
            prefs.edit()
                .putStringSet(KEY_TRACKED_PACKAGES, initialWallets)
                .putBoolean(KEY_TRACKED_INITIALIZED, true)
                .apply()
            return initialWallets
        }
        return prefs.getStringSet(KEY_TRACKED_PACKAGES, emptySet()).orEmpty()
    }

    fun setPackageTracked(context: Context, packageName: String, tracked: Boolean) {
        val current = getTrackedPackages(context).toMutableSet()
        if (tracked) {
            current.add(packageName)
        } else {
            current.remove(packageName)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_TRACKED_PACKAGES, current)
            .putBoolean(KEY_TRACKED_INITIALIZED, true)
            .apply()
    }

    fun isAiParserEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AI_PARSER_ENABLED, true)
    }

    fun setAiParserEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AI_PARSER_ENABLED, enabled)
            .apply()
    }

    fun isNotificationAccessEnabled(context: Context): Boolean {
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull() ?: return false
        val expected = ComponentName(context, PaySwitchNotificationListener::class.java)
        return flat.split(':').any { token ->
            val parsed = ComponentName.unflattenFromString(token)
            parsed == expected || (
                parsed?.packageName == expected.packageName &&
                    parsed.className == expected.className
                )
        }
    }

    fun openNotificationAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun loadTrackableApps(context: Context): List<TrackableAppOption> {
        val pm = context.packageManager
        val selfPkg = context.packageName
        val tracked = getTrackedPackages(context)
        val detectedWallets = WalletDiscoveryRepository.discoverWalletApps(context)
            .map { it.packageName }
            .toSet()

        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val flags = PackageManager.ResolveInfoFlags.of(0)
        val resolveInfos = runCatching {
            pm.queryIntentActivities(launchIntent, flags)
        }.getOrDefault(emptyList())

        val byPkg = LinkedHashMap<String, TrackableAppOption>()
        for (info in resolveInfos) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == selfPkg || pkg in byPkg) continue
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
        for (wallet in WalletDiscoveryRepository.discoverWalletApps(context)) {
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
                .thenBy { it.label.lowercase() }
        )
    }
}
