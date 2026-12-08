package com.wallet.shortcut

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.wallet.shortcut.data.TrackedAppsPreferences
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppPreferencesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun legacySharedPreferencesAreMigratedIntoDataStoreOnFirstRead() {
        context.getSharedPreferences(WALLET_PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("selected_target", SwitchTarget.DEFAULT_APPS.prefValue)
            .putStringSet("hidden_wallet_packages", setOf("com.hidden.wallet"))
            .putStringSet("tracked_notification_packages", setOf("com.cib.pay"))
            .putBoolean("tracked_notification_initialized", true)
            .putBoolean("ai_parser_enabled", false)
            .commit()

        assertEquals(SwitchTarget.DEFAULT_APPS, PaymentSettingsRouter.getSelectedTarget(context))
        assertEquals(setOf("com.cib.pay"), TrackedAppsPreferences.getTrackedPackages(context))
        assertFalse(TrackedAppsPreferences.isAiParserEnabled(context))

        // The legacy file is removed once its values live in DataStore.
        val legacyFile = File(context.dataDir, "shared_prefs/$WALLET_PREFS_NAME.xml")
        assertFalse(legacyFile.exists())
    }

    @Test
    fun writesAreVisibleToTheNextSynchronousRead() {
        PaymentSettingsRouter.setSelectedTarget(context, SwitchTarget.DEFAULT_APPS)
        WalletDiscoveryRepository.setAppVisible(context, "com.some.wallet", visible = false)
        TrackedAppsPreferences.setAiParserEnabled(context, false)

        assertEquals(SwitchTarget.DEFAULT_APPS, PaymentSettingsRouter.getSelectedTarget(context))
        assertFalse(TrackedAppsPreferences.isAiParserEnabled(context))
        TrackedAppsPreferences.setAiParserEnabled(context, true)
        assertEquals(true, TrackedAppsPreferences.isAiParserEnabled(context))
    }
}
