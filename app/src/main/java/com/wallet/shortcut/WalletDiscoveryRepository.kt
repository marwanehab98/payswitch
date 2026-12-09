package com.wallet.shortcut

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Drawable
import android.nfc.NfcAdapter
import android.nfc.cardemulation.CardEmulation
import android.nfc.cardemulation.HostApduService
import android.nfc.cardemulation.OffHostApduService
import android.provider.Settings
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

data class DiscoveredWalletApp(
    val packageName: String,
    val label: String,
    val isPaymentCategory: Boolean,
    val isGoogleWallet: Boolean,
    val isVisible: Boolean,
    val isDefault: Boolean = false
)

object WalletDiscoveryRepository {
    private val KEY_HIDDEN_PACKAGES = stringSetPreferencesKey("hidden_wallet_packages")
    private val KEY_SHOWN_PACKAGES = stringSetPreferencesKey("shown_wallet_packages")
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val GMS_PACKAGE = "com.google.android.gms"
    private const val GMS_TAP_AND_PAY_HCE_SERVICE =
        "com.google.android.gms.tapandpay.hce.service.TpHceService"
    private const val SECURE_NFC_PAYMENT_DEFAULT_COMPONENT = "nfc_payment_default_component"

    private val HCE_SERVICE_QUERIES = listOf(
        HostApduService.SERVICE_INTERFACE to HostApduService.SERVICE_META_DATA,
        OffHostApduService.SERVICE_INTERFACE to OffHostApduService.SERVICE_META_DATA
    )

    private val platformDefaultServiceChecker: (Context, ComponentName) -> Boolean =
        { context, component -> paymentDefaultChecker(context)(component) }

    /** Test seam; read from the tile, listener and UI threads. */
    @Volatile
    internal var isDefaultPaymentServiceChecker: (Context, ComponentName) -> Boolean =
        platformDefaultServiceChecker

    internal fun resetDefaultServiceChecker() {
        isDefaultPaymentServiceChecker = platformDefaultServiceChecker
    }

    /** An HCE or off-host payment service, with the meta-data key that describes its AID groups. */
    private class HceService(val info: ServiceInfo, val metaKey: String) {
        val packageName: String get() = info.packageName
        val component: ComponentName get() = ComponentName(info.packageName, info.name)
    }

    fun discoverWalletApps(context: Context): List<DiscoveredWalletApp> {
        val pm = context.packageManager
        val hidden = getStringSet(context, KEY_HIDDEN_PACKAGES)
        val explicitlyShown = getStringSet(context, KEY_SHOWN_PACKAGES)
        val googleWalletPkg = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE
        val services = queryHceServices(pm, context.packageName, withMetaData = true)

        // packageName -> isPaymentCategory. Only launchable apps are surfaced in the UI, but every
        // service (including Google Play Services' HCE service) still counts for default detection.
        val discovered = LinkedHashMap<String, Boolean>()
        val launchable = HashMap<String, Boolean>()
        for (service in services) {
            if (launchable.getOrPut(service.packageName) { isLaunchable(pm, service.packageName) }) {
                val isPayment = parseIsPaymentCategory(pm, service.info, service.metaKey)
                discovered[service.packageName] = (discovered[service.packageName] ?: false) || isPayment
            }
        }

        // Always include Google Wallet when installed even if its HCE service lives in Google Play Services
        val googleWalletInstalled = isLaunchable(pm, googleWalletPkg)
        if (googleWalletInstalled) {
            discovered[googleWalletPkg] = true
        }

        val defaultPackage = detectDefaultPaymentPackage(context, componentsByPackage(services), googleWalletInstalled)

        return discovered.entries.mapNotNull { (pkg, isPayment) ->
            resolveAppLabel(pm, pkg)?.let { label ->
                DiscoveredWalletApp(
                    packageName = pkg,
                    label = label,
                    isPaymentCategory = isPayment,
                    isGoogleWallet = pkg == googleWalletPkg,
                    isVisible = when (pkg) {
                        in hidden -> false
                        in explicitlyShown -> true
                        else -> isPayment
                    },
                    isDefault = pkg == defaultPackage
                )
            }
        }.sortedWith(
            compareByDescending<DiscoveredWalletApp> { it.isGoogleWallet }
                .thenByDescending { it.isPaymentCategory }
                .thenBy { it.label.lowercase(Locale.ROOT) }
        )
    }

    /**
     * Fast path for the Quick Settings tile: finds only the default payment app. Unlike
     * [discoverWalletApps] it skips AID-group XML parsing and label lookups for every other wallet.
     */
    fun resolveDefaultWalletApp(context: Context): DiscoveredWalletApp? {
        val pm = context.packageManager
        val googleWalletPkg = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE
        val components = componentsByPackage(queryHceServices(pm, context.packageName, withMetaData = false))
        return detectDefaultPaymentPackage(context, components, isLaunchable(pm, googleWalletPkg))
            // Same visibility rule as discovery: only launchable apps are surfaced.
            ?.takeIf { isLaunchable(pm, it) }
            ?.let { pkg ->
                resolveAppLabel(pm, pkg)?.let { label ->
                    DiscoveredWalletApp(
                        packageName = pkg,
                        label = label,
                        isPaymentCategory = true,
                        isGoogleWallet = pkg == googleWalletPkg,
                        isVisible = pkg !in getStringSet(context, KEY_HIDDEN_PACKAGES),
                        isDefault = true
                    )
                }
            }
    }

    /** Blocking, atomic read-modify-write; call off the main thread. */
    fun setAppVisible(context: Context, packageName: String, visible: Boolean) {
        AppPreferences.edit(context) { prefs ->
            val hidden = prefs[KEY_HIDDEN_PACKAGES].orEmpty().toMutableSet()
            val shown = prefs[KEY_SHOWN_PACKAGES].orEmpty().toMutableSet()
            if (visible) {
                hidden.remove(packageName)
                shown.add(packageName)
            } else {
                shown.remove(packageName)
                hidden.add(packageName)
            }
            prefs[KEY_HIDDEN_PACKAGES] = hidden
            prefs[KEY_SHOWN_PACKAGES] = shown
        }
    }

    fun buildLaunchIntent(context: Context, packageName: String): Intent? = context.packageManager
        .getLaunchIntentForPackage(packageName)
        ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    fun launchWalletApp(context: Context, packageName: String): Boolean {
        val intent = buildLaunchIntent(context, packageName) ?: return false

        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun loadAppIcon(context: Context, packageName: String): Drawable? = runCatching {
        context.packageManager.getApplicationIcon(packageName)
    }.getOrNull()

    private fun queryHceServices(pm: PackageManager, selfPackage: String, withMetaData: Boolean): List<HceService> {
        val flags = PackageManager.ResolveInfoFlags.of(if (withMetaData) PackageManager.GET_META_DATA.toLong() else 0L)
        return HCE_SERVICE_QUERIES.flatMap { (action, metaKey) ->
            runCatching { pm.queryIntentServices(Intent(action), flags) }
                .getOrDefault(emptyList())
                .mapNotNull { it.serviceInfo }
                .filter { it.packageName != null && it.name != null && it.packageName != selfPackage }
                .map { HceService(it, metaKey) }
        }
    }

    /** Service components grouped by package, in discovery order. */
    private fun componentsByPackage(services: List<HceService>): Map<String, List<ComponentName>> =
        services.groupBy(keySelector = { it.packageName }, valueTransform = { it.component })

    private fun isLaunchable(pm: PackageManager, packageName: String): Boolean = pm.getLaunchIntentForPackage(packageName) != null

    private fun detectDefaultPaymentPackage(
        context: Context,
        serviceComponentsByPkg: Map<String, List<ComponentName>>,
        googleWalletInstalled: Boolean
    ): String? {
        val checker = isDefaultPaymentServiceChecker
        // Resolve the NFC adapter / CardEmulation once per scan instead of once per service.
        val isDefaultService: (ComponentName) -> Boolean = if (checker === platformDefaultServiceChecker) {
            paymentDefaultChecker(context)
        } else {
            { component -> checker(context, component) }
        }
        val gmsTapAndPay = ComponentName(GMS_PACKAGE, GMS_TAP_AND_PAY_HCE_SERVICE)

        val defaultPackage =
            // 1. Primary path: ask CardEmulation about each discovered HCE/off-host service.
            serviceComponentsByPkg.entries.firstOrNull { (_, components) -> components.any(isDefaultService) }?.key
                // 2. Google Play Services' TapAndPay HCE service, which backs Google Wallet.
                ?: GMS_PACKAGE.takeIf { googleWalletInstalled && isDefaultService(gmsTapAndPay) }
                // 3. Fallback for pre-ROLE_WALLET / legacy Settings.Secure component storage.
                ?: legacySecureDefaultPackage(context)

        // Google Wallet's payments run in Play Services; show the wallet app, not GMS.
        return if (defaultPackage == GMS_PACKAGE && googleWalletInstalled) {
            PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE
        } else {
            defaultPackage
        }
    }

    private fun legacySecureDefaultPackage(context: Context): String? = runCatching {
        Settings.Secure.getString(context.contentResolver, SECURE_NFC_PAYMENT_DEFAULT_COMPONENT)
    }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?.let { ComponentName.unflattenFromString(it)?.packageName }

    /** One NFC adapter / CardEmulation lookup, reused for every component of a scan. */
    private fun paymentDefaultChecker(context: Context): (ComponentName) -> Boolean {
        val cardEmulation = runCatching {
            NfcAdapter.getDefaultAdapter(context)?.let { CardEmulation.getInstance(it) }
        }.getOrNull() ?: return { false }
        return { component ->
            runCatching {
                cardEmulation.isDefaultServiceForCategory(component, CardEmulation.CATEGORY_PAYMENT)
            }.getOrDefault(false)
        }
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? = runCatching {
        val appInfo = pm.getApplicationInfo(
            packageName,
            PackageManager.ApplicationInfoFlags.of(0)
        )
        pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
    }.getOrNull()

    private fun parseIsPaymentCategory(pm: PackageManager, serviceInfo: ServiceInfo, metaKey: String): Boolean {
        val parser = runCatching {
            serviceInfo.loadXmlMetaData(pm, metaKey)
        }.getOrNull() ?: return true // If metadata XML isn't readable, default to visible so bank apps aren't missed

        var foundAnyAidGroup = false
        return try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "aid-group") {
                    foundAnyAidGroup = true
                    val category = parser.getAttributeValue(ANDROID_NS, "category")
                        ?: parser.getAttributeValue(null, "category")
                    if (category == CardEmulation.CATEGORY_PAYMENT) {
                        return true
                    }
                }
                event = parser.next()
            }
            !foundAnyAidGroup
        } catch (_: Exception) {
            true
        } finally {
            parser.close()
        }
    }

    private fun getStringSet(context: Context, key: Preferences.Key<Set<String>>): Set<String> = AppPreferences.read(context)[key].orEmpty()
}
