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

    private val platformDefaultServiceChecker: (Context, ComponentName) -> Boolean =
        ::defaultIsDefaultPaymentService

    /** Test seam; read from the tile, listener and UI threads. */
    @Volatile
    internal var isDefaultPaymentServiceChecker: (Context, ComponentName) -> Boolean =
        platformDefaultServiceChecker

    internal fun resetDefaultServiceChecker() {
        isDefaultPaymentServiceChecker = platformDefaultServiceChecker
    }

    fun discoverWalletApps(context: Context): List<DiscoveredWalletApp> {
        val pm = context.packageManager
        val selfPackage = context.packageName
        val hidden = getStringSet(context, KEY_HIDDEN_PACKAGES)
        val explicitlyShown = getStringSet(context, KEY_SHOWN_PACKAGES)
        val googleWalletPkg = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE

        val discovered = LinkedHashMap<String, Boolean>() // packageName -> isPaymentCategory
        val serviceComponentsByPkg = LinkedHashMap<String, MutableList<ComponentName>>()

        val queries = listOf(
            HostApduService.SERVICE_INTERFACE to HostApduService.SERVICE_META_DATA,
            OffHostApduService.SERVICE_INTERFACE to OffHostApduService.SERVICE_META_DATA
        )

        val flags = PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())

        for ((action, metaKey) in queries) {
            val services = runCatching {
                pm.queryIntentServices(Intent(action), flags)
            }.getOrDefault(emptyList())

            for (resolveInfo in services) {
                val serviceInfo = resolveInfo.serviceInfo ?: continue
                val pkg = serviceInfo.packageName ?: continue
                val serviceName = serviceInfo.name ?: continue
                if (pkg == selfPackage) continue

                serviceComponentsByPkg
                    .getOrPut(pkg) { mutableListOf() }
                    .add(ComponentName(pkg, serviceName))

                // Only surface launchable apps in the UI (GMS HCE services still count for default detection)
                if (pm.getLaunchIntentForPackage(pkg) == null) continue

                val isPayment = parseIsPaymentCategory(pm, serviceInfo, metaKey)
                val previous = discovered[pkg] ?: false
                discovered[pkg] = previous || isPayment
            }
        }

        // Always include Google Wallet when installed even if its HCE service lives in Google Play Services
        val googleWalletInstalled = pm.getLaunchIntentForPackage(googleWalletPkg) != null
        if (googleWalletInstalled) {
            discovered[googleWalletPkg] = true
        }

        val defaultPackage = detectDefaultPaymentPackage(
            context = context,
            serviceComponentsByPkg = serviceComponentsByPkg,
            googleWalletInstalled = googleWalletInstalled
        )

        return discovered.entries.mapNotNull { (pkg, isPayment) ->
            val label = resolveAppLabel(pm, pkg) ?: return@mapNotNull null
            val isGoogle = pkg == googleWalletPkg
            val visible = when {
                pkg in hidden -> false
                pkg in explicitlyShown -> true
                else -> isPayment
            }
            DiscoveredWalletApp(
                packageName = pkg,
                label = label,
                isPaymentCategory = isPayment,
                isGoogleWallet = isGoogle,
                isVisible = visible,
                isDefault = pkg == defaultPackage
            )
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
        val selfPackage = context.packageName
        val googleWalletPkg = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE
        val serviceComponentsByPkg = LinkedHashMap<String, MutableList<ComponentName>>()
        val flags = PackageManager.ResolveInfoFlags.of(0)
        for (action in listOf(HostApduService.SERVICE_INTERFACE, OffHostApduService.SERVICE_INTERFACE)) {
            val services = runCatching { pm.queryIntentServices(Intent(action), flags) }.getOrDefault(emptyList())
            for (resolveInfo in services) {
                val serviceInfo = resolveInfo.serviceInfo ?: continue
                val pkg = serviceInfo.packageName ?: continue
                val serviceName = serviceInfo.name ?: continue
                if (pkg == selfPackage) continue
                serviceComponentsByPkg.getOrPut(pkg) { mutableListOf() }.add(ComponentName(pkg, serviceName))
            }
        }
        val googleWalletInstalled = pm.getLaunchIntentForPackage(googleWalletPkg) != null
        val pkg = detectDefaultPaymentPackage(context, serviceComponentsByPkg, googleWalletInstalled)
            ?: return null
        // Same visibility rule as discovery: only launchable apps are surfaced.
        if (pm.getLaunchIntentForPackage(pkg) == null) return null
        val label = resolveAppLabel(pm, pkg) ?: return null
        val visible = when (pkg) {
            in getStringSet(context, KEY_HIDDEN_PACKAGES) -> false
            else -> true
        }
        return DiscoveredWalletApp(
            packageName = pkg,
            label = label,
            isPaymentCategory = true,
            isGoogleWallet = pkg == googleWalletPkg,
            isVisible = visible,
            isDefault = true
        )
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

    fun buildLaunchIntent(context: Context, packageName: String): Intent? {
        return context.packageManager
            .getLaunchIntentForPackage(packageName)
            ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    fun launchWalletApp(context: Context, packageName: String): Boolean {
        val intent = buildLaunchIntent(context, packageName) ?: return false

        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun loadAppIcon(context: Context, packageName: String): Drawable? {
        return runCatching {
            context.packageManager.getApplicationIcon(packageName)
        }.getOrNull()
    }

    private fun detectDefaultPaymentPackage(
        context: Context,
        serviceComponentsByPkg: Map<String, List<ComponentName>>,
        googleWalletInstalled: Boolean
    ): String? {
        val googleWalletPkg = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE
        val checker = isDefaultPaymentServiceChecker
        // Resolve the NFC adapter / CardEmulation once per scan instead of once per service.
        val isDefaultService: (ComponentName) -> Boolean = if (checker === platformDefaultServiceChecker) {
            paymentDefaultChecker(context)
        } else {
            { component -> checker(context, component) }
        }

        // 1. Primary path: query Android's CardEmulation API for each discovered HCE/Off-Host service
        for ((pkg, components) in serviceComponentsByPkg) {
            for (component in components) {
                if (isDefaultService(component)) {
                    return if (pkg == GMS_PACKAGE && googleWalletInstalled) {
                        googleWalletPkg
                    } else {
                        pkg
                    }
                }
            }
        }

        // 2. Explicit check for Google Play Services TapAndPay HCE service backing Google Wallet
        if (googleWalletInstalled) {
            val gmsTapAndPay = ComponentName(GMS_PACKAGE, GMS_TAP_AND_PAY_HCE_SERVICE)
            if (isDefaultService(gmsTapAndPay)) {
                return googleWalletPkg
            }
        }

        // 3. Fallback for pre-ROLE_WALLET / legacy Settings.Secure component storage
        val secureComponent = runCatching {
            Settings.Secure.getString(context.contentResolver, SECURE_NFC_PAYMENT_DEFAULT_COMPONENT)
        }.getOrNull()

        if (!secureComponent.isNullOrBlank()) {
            val parsed = ComponentName.unflattenFromString(secureComponent)
            val pkg = parsed?.packageName
            if (pkg != null) {
                return if (pkg == GMS_PACKAGE && googleWalletInstalled) {
                    googleWalletPkg
                } else {
                    pkg
                }
            }
        }

        return null
    }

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

    private fun defaultIsDefaultPaymentService(
        context: Context,
        component: ComponentName
    ): Boolean {
        return runCatching {
            val adapter = NfcAdapter.getDefaultAdapter(context) ?: return false
            val cardEmulation = CardEmulation.getInstance(adapter) ?: return false
            cardEmulation.isDefaultServiceForCategory(component, CardEmulation.CATEGORY_PAYMENT)
        }.getOrDefault(false)
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? {
        return runCatching {
            val appInfo = pm.getApplicationInfo(
                packageName,
                PackageManager.ApplicationInfoFlags.of(0)
            )
            pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
        }.getOrNull()
    }

    private fun parseIsPaymentCategory(
        pm: PackageManager,
        serviceInfo: ServiceInfo,
        metaKey: String
    ): Boolean {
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

    private fun getStringSet(context: Context, key: Preferences.Key<Set<String>>): Set<String> =
        AppPreferences.read(context)[key].orEmpty()
}
