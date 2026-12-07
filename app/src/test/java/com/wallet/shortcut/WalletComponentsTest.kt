package com.wallet.shortcut

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import android.service.quicksettings.Tile
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WalletComponentsTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("wallet_shortcut_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        registerSettingsHandler(Settings.ACTION_NFC_PAYMENT_SETTINGS)
        registerSettingsHandler(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
    }

    @Test
    fun launcherIntentResolvesToWalletPreferencesActivity() {
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(context.packageName)
        }
        val resolved = context.packageManager.resolveActivity(launcherIntent, 0)
        assertNotNull(resolved)
        assertEquals(
            WalletPreferencesActivity::class.java.name,
            resolved!!.activityInfo.name
        )
    }

    @Test
    fun lockScreenActivityLaunchesSavedTargetWhenNoExtraAndFinishes() {
        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.DEFAULT_APPS)

        val controller = Robolectric.buildActivity(LockScreenWalletActivity::class.java).create()
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, launched.action)
    }

    @Test
    fun lockScreenActivityHonorsTargetExtraAndFinishes() {
        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.NFC_PAYMENTS)

        val intent = Intent(context, LockScreenWalletActivity::class.java).apply {
            putExtra(PaymentSettingsRouter.EXTRA_TARGET, SwitchTarget.DEFAULT_APPS.prefValue)
        }
        val controller = Robolectric.buildActivity(LockScreenWalletActivity::class.java, intent).create()
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        val launched = shadowOf(activity).nextStartedActivity
        assertNotNull(launched)
        assertEquals(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, launched.action)
    }

    @Test
    fun tileServiceUpdatesSubtitleAndBuildsCollapsePendingIntent() {
        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.NFC_PAYMENTS)

        val service = Robolectric.buildService(WalletTileService::class.java).create().get()
        service.onStartListening()

        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertEquals("Tap to Pay", service.qsTile.label)
        assertEquals("NFC", service.qsTile.subtitle)

        val pendingIntent = service.createLaunchPendingIntent()
        val savedIntent = shadowOf(pendingIntent).savedIntent
        assertEquals(Settings.ACTION_NFC_PAYMENT_SETTINGS, savedIntent.action)
        assertTrue(savedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        // Switching target updates tile subtitle and PendingIntent target when no default wallet is detected
        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.DEFAULT_APPS)
        service.onStartListening()
        assertEquals("Default apps", service.qsTile.subtitle)
        assertEquals(
            Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS,
            shadowOf(service.createLaunchPendingIntent()).savedIntent.action
        )
    }

    @Test
    fun tileServiceShowsActiveDefaultWalletNameAndOpensDefaultAppOnClick() {
        val cibPkg = "com.cib.pay"
        val shadowPm = shadowOf(context.packageManager)
        val launcher = ComponentName(cibPkg, "$cibPkg.MainActivity")
        shadowPm.addActivityIfNotPresent(launcher)
        shadowPm.addIntentFilterForActivity(
            launcher,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        )
        val hce = ComponentName(cibPkg, "$cibPkg.HceService")
        shadowPm.addServiceIfNotPresent(hce)
        shadowPm.addIntentFilterForService(
            hce,
            IntentFilter(android.nfc.cardemulation.HostApduService.SERVICE_INTERFACE)
        )

        try {
            WalletDiscoveryRepository.isDefaultPaymentServiceChecker = { _, component ->
                component.packageName == cibPkg
            }
            val service = Robolectric.buildService(WalletTileService::class.java).create().get()
            service.onStartListening()

            assertEquals("Tap to Pay", service.qsTile.label)
            assertEquals(cibPkg, service.qsTile.subtitle)

            val savedIntent = shadowOf(service.createLaunchPendingIntent()).savedIntent
            assertEquals(cibPkg, savedIntent.component?.packageName ?: savedIntent.`package`)
            assertTrue(savedIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        } finally {
            WalletDiscoveryRepository.resetDefaultServiceChecker()
        }
    }

    private fun registerSettingsHandler(action: String) {
        val shadowPm = shadowOf(context.packageManager)
        val component = ComponentName(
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
