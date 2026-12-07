package com.wallet.shortcut

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.wallet.shortcut.ui.PreferencesScreen
import com.wallet.shortcut.ui.WalletExpressiveTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-420dpi")
class PreferencesScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun walletTabShowsVisibleWalletAppsAndLaunchesSelectedApp() {
        var launchedPackage: String? = null
        var openedNowCount = 0

        val apps = listOf(
            DiscoveredWalletApp(
                packageName = PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE,
                label = "Google Wallet",
                isPaymentCategory = true,
                isGoogleWallet = true,
                isVisible = true
            ),
            DiscoveredWalletApp(
                packageName = "eg.com.nbe.ebc.hce.prod",
                label = "NBE Tap & Pay",
                isPaymentCategory = true,
                isGoogleWallet = false,
                isVisible = true,
                isDefault = true
            ),
            DiscoveredWalletApp(
                packageName = "com.hidden.wallet",
                label = "Hidden Bank",
                isPaymentCategory = true,
                isGoogleWallet = false,
                isVisible = false
            )
        )

        composeRule.setContent {
            WalletExpressiveTheme {
                PreferencesScreen(
                    selectedTarget = SwitchTarget.NFC_PAYMENTS,
                    walletApps = apps,
                    onSelectTarget = {},
                    onOpenNow = { openedNowCount++ },
                    onOpenWalletApp = { launchedPackage = it },
                    onToggleWalletApp = { _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("tab_wallet").assertIsSelected()
        composeRule.onNodeWithTag("hero_wallet_card").assertIsDisplayed()
        composeRule.onNodeWithTag("hero_default_wallet_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("wallet_app_com.hidden.wallet").assertDoesNotExist()
        composeRule.onNodeWithTag(
            "badge_default_${PaymentSettingsRouter.GOOGLE_WALLET_PACKAGE}",
            useUnmergedTree = true
        ).assertDoesNotExist()

        composeRule.onNodeWithTag("wallet_app_eg.com.nbe.ebc.hce.prod")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(
            "badge_default_eg.com.nbe.ebc.hce.prod",
            useUnmergedTree = true
        ).assertIsDisplayed()

        composeRule.onNodeWithTag("wallet_app_eg.com.nbe.ebc.hce.prod")
            .performClick()
        assertEquals("eg.com.nbe.ebc.hce.prod", launchedPackage)

        composeRule.onNodeWithTag("fab_quick_switch")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, openedNowCount)
    }

    @Test
    fun settingsTabOpensManageWalletAppsAndTogglesVisibility() {
        var selected by mutableStateOf(SwitchTarget.NFC_PAYMENTS)
        var apps by mutableStateOf(
            listOf(
                DiscoveredWalletApp(
                    packageName = "com.cib.pay",
                    label = "CIB Pay",
                    isPaymentCategory = true,
                    isGoogleWallet = false,
                    isVisible = true
                )
            )
        )

        composeRule.setContent {
            WalletExpressiveTheme {
                PreferencesScreen(
                    selectedTarget = selected,
                    walletApps = apps,
                    onSelectTarget = { selected = it },
                    onOpenNow = {},
                    onOpenWalletApp = {},
                    onToggleWalletApp = { pkg, visible ->
                        apps = apps.map { if (it.packageName == pkg) it.copy(isVisible = visible) else it }
                    }
                )
            }
        }

        // Switch to Settings tab and change default destination
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("tab_settings").assertIsSelected()
        composeRule.onNodeWithTag("option_default_apps").performClick()
        assertEquals(SwitchTarget.DEFAULT_APPS, selected)

        // Open Manage wallet apps sub-page and toggle CIB Pay off
        composeRule.onNodeWithTag("row_manage_wallet_apps").performClick()
        composeRule.onNodeWithTag("switch_com.cib.pay").assertIsDisplayed().performClick()
        assertEquals(false, apps.first().isVisible)

        // Navigate back to Settings → Wallet tab and verify CIB Pay is now hidden
        composeRule.onNodeWithTag("button_manage_back").performClick()
        composeRule.onNodeWithTag("tab_wallet").performClick()
        composeRule.onNodeWithTag("wallet_app_com.cib.pay").assertDoesNotExist()
    }

    @Test
    fun activityTabDisplaysMonthlySummaryAndTransactionsAndTrackedAppsSubScreenWorks() {
        var trackedApps by mutableStateOf(
            listOf(
                com.wallet.shortcut.data.TrackableAppOption(
                    packageName = "com.cib.pay",
                    label = "CIB Pay",
                    isDetectedWallet = true,
                    isTracked = true
                )
            )
        )
        val nowMs = System.currentTimeMillis()
        val transactions = listOf(
            com.wallet.shortcut.data.TransactionRecord(
                id = 42L,
                dedupKey = "tx-42",
                sourcePackage = "com.cib.pay",
                walletLabel = "CIB Pay",
                amountMinor = 24550L,
                currency = "EGP",
                merchant = "Carrefour Maadi",
                category = com.wallet.shortcut.data.SpendingCategory.GROCERIES,
                cardLast4 = "4821",
                transactionTimeMs = nowMs,
                parseSource = com.wallet.shortcut.data.ParseSource.AI
            )
        )

        composeRule.setContent {
            WalletExpressiveTheme {
                PreferencesScreen(
                    selectedTarget = SwitchTarget.NFC_PAYMENTS,
                    walletApps = emptyList(),
                    onSelectTarget = {},
                    onOpenNow = {},
                    onOpenWalletApp = {},
                    onToggleWalletApp = { _, _ -> },
                    transactions = transactions,
                    trackableApps = trackedApps,
                    notificationAccessEnabled = true,
                    aiStatus = com.wallet.shortcut.data.AiParserStatus.READY,
                    onToggleTrackedApp = { pkg, tracked ->
                        trackedApps = trackedApps.map {
                            if (it.packageName == pkg) it.copy(isTracked = tracked) else it
                        }
                    }
                )
            }
        }

        // Open Activity tab and verify monthly summary card + transaction row
        composeRule.onNodeWithTag("tab_activity").performClick()
        composeRule.onNodeWithTag("tab_activity").assertIsSelected()
        composeRule.onNodeWithTag("card_monthly_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("tx_row_42").performScrollTo().assertIsDisplayed()

        // Open Settings -> Tracked apps sub-screen and toggle CIB Pay
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("row_tracked_apps").performScrollTo().performClick()
        composeRule.onNodeWithTag("tracked_switch_com.cib.pay").assertIsDisplayed().performClick()
        assertEquals(false, trackedApps.first().isTracked)
        composeRule.onNodeWithTag("button_tracked_back").performClick()
    }
}
