package com.wallet.shortcut

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.ui.ActivityTabContent
import com.wallet.shortcut.ui.WalletExpressiveTheme
import com.wallet.shortcut.ui.markUserEditedIfChanged
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Compose regression tests for the Activity tab sheets (audit findings #2 and #19). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-420dpi")
class ActivityScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val tx = TransactionRecord(
        id = 7L,
        dedupKey = "tx-7",
        sourcePackage = "com.cib.pay",
        walletLabel = "CIB Pay",
        amountMinor = 24_550L,
        currency = "EGP",
        merchant = "Carrefour",
        category = SpendingCategory.GROCERIES,
        transactionTimeMs = System.currentTimeMillis(),
        parseSource = ParseSource.AI
    )

    @Test
    fun deleteRequiresConfirmation() {
        val deleted = mutableListOf<Long>()
        setContent(onDelete = { deleted += it })

        composeRule.onNodeWithTag("tx_row_7").performClick()
        composeRule.onNodeWithTag("button_delete_tx").performScrollTo().performClick()
        assertTrue("delete must not happen before confirmation", deleted.isEmpty())

        composeRule.onNodeWithTag("button_confirm_delete_tx").assertIsDisplayed().performClick()
        assertEquals(listOf(7L), deleted)
    }

    @Test
    fun invalidAmountDisablesSaveInsteadOfCrashing() {
        var saved: TransactionRecord? = null
        setContent(onUpdate = { saved = it })

        composeRule.onNodeWithTag("tx_row_7").performClick()
        val amount = composeRule.onNodeWithTag("input_edit_amount")
        amount.performTextClearance()
        amount.performTextInput("NaN") // used to throw from roundToLong() and crash the app
        composeRule.onNodeWithTag("button_save_tx").performScrollTo().assertIsNotEnabled()

        amount.performTextClearance()
        amount.performTextInput("99,50")
        composeRule.onNodeWithTag("button_save_tx").assertIsEnabled().performClick()

        val result = checkNotNull(saved) { "onUpdateTransaction was not called" }
        assertEquals(9_950L, result.amountMinor)
        assertEquals(ParseSource.MANUAL, result.parseSource) // protected from later re-parsing
    }

    @Test
    fun unchangedEditsKeepTheOriginalParseSource() {
        assertEquals(ParseSource.AI, tx.copy(note = "lunch").markUserEditedIfChanged(tx).parseSource)
        assertEquals(ParseSource.MANUAL, tx.copy(merchant = "Spinneys").markUserEditedIfChanged(tx).parseSource)
        assertNull(tx.markUserEditedIfChanged(tx).note)
    }

    private fun setContent(
        onUpdate: (TransactionRecord) -> Unit = {},
        onDelete: (Long) -> Unit = {}
    ) {
        composeRule.setContent {
            WalletExpressiveTheme {
                ActivityTabContent(
                    transactions = listOf(tx),
                    selectedMonth = YearMonth.from(
                        Instant.ofEpochMilli(tx.transactionTimeMs).atZone(ZoneId.systemDefault())
                    ),
                    defaultCurrency = "EGP",
                    notificationAccessEnabled = true,
                    aiStatus = AiParserStatus.READY,
                    syncProgressMessage = null,
                    cardBackground = Color.White,
                    onSelectMonth = {},
                    onOpenNotificationAccess = {},
                    onDownloadAiModel = {},
                    onAddManualTransaction = { _, _, _, _, _ -> },
                    onUpdateTransaction = onUpdate,
                    onDeleteTransaction = onDelete,
                    onReparseTransaction = {}
                )
            }
        }
    }
}
