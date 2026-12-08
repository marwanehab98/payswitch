package com.wallet.shortcut

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsToggleable
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.wallet.shortcut.ui.PreferencesScreen
import com.wallet.shortcut.ui.WalletExpressiveTheme
import com.wallet.shortcut.ui.WalletScreenActions
import com.wallet.shortcut.ui.WalletUiState
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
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
                    state = WalletUiState(walletApps = apps),
                    actions = object : WalletScreenActions {
                        override fun openSelectedTarget() {
                            openedNowCount++
                        }
                        override fun openWalletApp(packageName: String) {
                            launchedPackage = packageName
                        }
                    }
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
                    state = WalletUiState(selectedTarget = selected, walletApps = apps),
                    actions = object : WalletScreenActions {
                        override fun selectTarget(target: SwitchTarget) {
                            selected = target
                        }
                        override fun toggleWalletApp(packageName: String, visible: Boolean) {
                            apps = apps.map { if (it.packageName == packageName) it.copy(isVisible = visible) else it }
                        }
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
        // The Switch is decorative inside a toggleable row, so it only exists in the unmerged tree
        composeRule.onNodeWithTag("switch_com.cib.pay", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("manage_row_com.cib.pay")
            .assertIsToggleable()
            .assertIsOn()
            .performClick()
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
                    state = WalletUiState(
                        transactions = transactions,
                        selectedMonth = YearMonth.now(),
                        transactionCount = transactions.size,
                        trackableApps = trackedApps,
                        notificationAccessEnabled = true,
                        aiStatus = com.wallet.shortcut.data.AiParserStatus.READY
                    ),
                    actions = object : WalletScreenActions {
                        override fun toggleTrackedApp(packageName: String, tracked: Boolean) {
                            trackedApps = trackedApps.map {
                                if (it.packageName == packageName) it.copy(isTracked = tracked) else it
                            }
                        }
                    }
                )
            }
        }

        // Open Activity tab and verify monthly summary card + transaction row
        composeRule.onNodeWithTag("tab_activity").performClick()
        composeRule.onNodeWithTag("tab_activity").assertIsSelected()
        composeRule.onNodeWithTag("card_monthly_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("activity_tab_content").performScrollToNode(hasTestTag("tx_row_42"))
        composeRule.onNodeWithTag("tx_row_42").assertIsDisplayed()

        // Open Settings -> Tracked apps sub-screen and toggle CIB Pay
        composeRule.onNodeWithTag("tab_settings").performClick()
        composeRule.onNodeWithTag("row_tracked_apps").performScrollTo().performClick()
        composeRule.onNodeWithTag("tracked_switch_com.cib.pay", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("tracked_row_com.cib.pay").assertIsOn().performClick()
        assertEquals(false, trackedApps.first().isTracked)
        composeRule.onNodeWithTag("button_tracked_back").performClick()
    }
}
