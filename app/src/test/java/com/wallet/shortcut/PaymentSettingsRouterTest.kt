package com.wallet.shortcut

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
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
class PaymentSettingsRouterTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("wallet_shortcut_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun defaultsToNfcPaymentsAndPersistsSelection() {
        assertEquals(SwitchTarget.NFC_PAYMENTS, PaymentSettingsRouter.getSelectedTarget(context))

        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.DEFAULT_APPS)
        assertEquals(SwitchTarget.DEFAULT_APPS, PaymentSettingsRouter.getSelectedTarget(context))
    }

    @Test
    fun buildBestIntentUsesPrimaryWhenResolvable() {
        registerSettingsHandler(Settings.ACTION_NFC_PAYMENT_SETTINGS)
        registerSettingsHandler(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

        val intent = PaymentSettingsRouter.buildBestIntent(context, SwitchTarget.NFC_PAYMENTS)
        assertEquals(Settings.ACTION_NFC_PAYMENT_SETTINGS, intent.action)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
    }

    @Test
    fun buildBestIntentFallsBackWhenPrimaryMissing() {
        registerSettingsHandler(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)

        val intent = PaymentSettingsRouter.buildBestIntent(context, SwitchTarget.NFC_PAYMENTS)
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, intent.action)
    }

    @Test
    fun googleWalletDetectionReflectsPackagePresence() {
        assertFalse(PaymentSettingsRouter.isGoogleWalletInstalled(context))

        val shadowPm = shadowOf(context.packageManager)
        val component = android.content.ComponentName(
            PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE,
            "${PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE}.MainActivity"
        )
        shadowPm.addActivityIfNotPresent(component)
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        )

        assertTrue(PaymentSettingsRouter.isGoogleWalletInstalled(context))
        val resolved = PaymentSettingsRouter.getGoogleWalletLaunchIntent(context)
        assertNotNull(resolved)
        assertTrue(resolved!!.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    private fun registerSettingsHandler(action: String) {
        val shadowPm = shadowOf(context.packageManager)
        val component = android.content.ComponentName(
            "com.android.settings",
            "com.android.settings.Handler_${action.substringAfterLast('.')}"
        )
        shadowPm.addActivityIfNotPresent(component)
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) }
        )
    }
}
