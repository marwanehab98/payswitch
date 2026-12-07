package com.wallet.shortcut

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.cardemulation.HostApduService
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WalletDiscoveryRepositoryTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("wallet_shortcut_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        WalletDiscoveryRepository.resetDefaultServiceChecker()
    }

    @After
    fun tearDown() {
        WalletDiscoveryRepository.resetDefaultServiceChecker()
    }

    @Test
    fun discoversInstalledHceWalletAppsAndGoogleWallet() {
        installFakeWalletApp(
            packageName = "eg.com.nbe.ebc.hce.prod",
            hasHceService = true
        )
        installFakeWalletApp(
            packageName = "com.cib.pay",
            hasHceService = true
        )
        installFakeWalletApp(
            packageName = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE,
            hasHceService = false
        )

        val apps = WalletDiscoveryRepository.discoverWalletApps(context)

        assertEquals(3, apps.size)
        // Google Wallet is sorted first
        assertEquals(PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE, apps.first().packageName)
        assertTrue(apps.first().isGoogleWallet)
        assertTrue(apps.all { it.isVisible })
        assertTrue(apps.none { it.isDefault })
    }

    @Test
    fun hidesAndReShowsAppsViaPersistence() {
        val cibPkg = "com.cib.pay"
        installFakeWalletApp(packageName = cibPkg, hasHceService = true)

        assertTrue(
            WalletDiscoveryRepository.discoverWalletApps(context)
                .first { it.packageName == cibPkg }
                .isVisible
        )

        WalletDiscoveryRepository.setAppVisible(context, cibPkg, false)
        assertFalse(
            WalletDiscoveryRepository.discoverWalletApps(context)
                .first { it.packageName == cibPkg }
                .isVisible
        )

        WalletDiscoveryRepository.setAppVisible(context, cibPkg, true)
        assertTrue(
            WalletDiscoveryRepository.discoverWalletApps(context)
                .first { it.packageName == cibPkg }
                .isVisible
        )
    }

    @Test
    fun detectsActiveDefaultBankWalletApp() {
        val cibPkg = "com.cib.pay"
        val nbePkg = "eg.com.nbe.ebc.hce.prod"
        installFakeWalletApp(packageName = cibPkg, hasHceService = true)
        installFakeWalletApp(packageName = nbePkg, hasHceService = true)

        WalletDiscoveryRepository.isDefaultPaymentServiceChecker = { _, component ->
            component.packageName == cibPkg
        }

        val apps = WalletDiscoveryRepository.discoverWalletApps(context)
        assertTrue(apps.first { it.packageName == cibPkg }.isDefault)
        assertFalse(apps.first { it.packageName == nbePkg }.isDefault)

        val resolvedDefault = WalletDiscoveryRepository.resolveDefaultWalletApp(context)
        assertNotNull(resolvedDefault)
        assertEquals(cibPkg, resolvedDefault!!.packageName)
    }

    @Test
    fun mapsGooglePlayServicesTapAndPayServiceToGoogleWallet() {
        val cibPkg = "com.cib.pay"
        installFakeWalletApp(packageName = cibPkg, hasHceService = true)
        installFakeWalletApp(
            packageName = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE,
            hasHceService = false
        )

        WalletDiscoveryRepository.isDefaultPaymentServiceChecker = { _, component ->
            component.packageName == "com.google.android.gms" &&
                component.className == "com.google.android.gms.tapandpay.hce.service.TpHceService"
        }

        val apps = WalletDiscoveryRepository.discoverWalletApps(context)
        val googleWallet = apps.first { it.isGoogleWallet }
        assertTrue(googleWallet.isDefault)
        assertFalse(apps.first { it.packageName == cibPkg }.isDefault)
    }

    private fun installFakeWalletApp(packageName: String, hasHceService: Boolean) {
        val shadowPm = shadowOf(context.packageManager)

        val launcherComponent = ComponentName(packageName, "$packageName.MainActivity")
        shadowPm.addActivityIfNotPresent(launcherComponent)
        shadowPm.addIntentFilterForActivity(
            launcherComponent,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        )

        if (hasHceService) {
            val hceComponent = ComponentName(packageName, "$packageName.HcePaymentService")
            shadowPm.addServiceIfNotPresent(hceComponent)
            shadowPm.addIntentFilterForService(
                hceComponent,
                IntentFilter(HostApduService.SERVICE_INTERFACE)
            )
        }
    }
}
