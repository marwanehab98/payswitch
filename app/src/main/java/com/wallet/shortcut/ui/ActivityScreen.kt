package com.wallet.shortcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wallet.shortcut.R
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.data.formatMinorAmount
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityTabContent(
    transactions: List<TransactionRecord>,
    notificationAccessEnabled: Boolean,
    aiStatus: AiParserStatus,
    syncProgressMessage: String?,
    cardBackground: Color,
    onOpenNotificationAccess: () -> Unit,
    onDownloadAiModel: () -> Unit,
    onAddManualTransaction: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit,
    onUpdateTransaction: (TransactionRecord) -> Unit,
    onDeleteTransaction: (Long) -> Unit,
    onReparseTransaction: (TransactionRecord) -> Unit
) {
    val now = remember { Calendar.getInstance() }
    var selectedYear by rememberSaveable { mutableIntStateOf(now.get(Calendar.YEAR)) }
    var selectedMonth by rememberSaveable { mutableIntStateOf(now.get(Calendar.MONTH) + 1) } // 1..12
    var selectedWalletFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCategoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var editingTransaction by remember { mutableStateOf<TransactionRecord?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }

    val monthTransactions = remember(transactions, selectedYear, selectedMonth) {
        transactions.filter { tx ->
            val cal = Calendar.getInstance().apply { timeInMillis = tx.transactionTimeMs }
            cal.get(Calendar.YEAR) == selectedYear && (cal.get(Calendar.MONTH) + 1) == selectedMonth
        }
    }

    val filteredTransactions = remember(monthTransactions, selectedWalletFilter, selectedCategoryFilter) {
        monthTransactions.filter { tx ->
            val matchesWallet = selectedWalletFilter == null || tx.walletLabel == selectedWalletFilter
            val matchesCategory = selectedCategoryFilter == null || tx.category.name == selectedCategoryFilter
            matchesWallet && matchesCategory
        }
    }

    val monthLabel = remember(selectedYear, selectedMonth) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, selectedYear)
            set(Calendar.MONTH, selectedMonth - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(cal.time)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("activity_tab_content"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Notification Access onboarding prompt
        if (!notificationAccessEnabled) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("card_enable_notification_access"),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        IconBadge(
                            iconRes = R.drawable.ic_notifications_monochrome,
                            containerColor = MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onSecondary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-track tap to pay purchases",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "100% offline · Parsed on-device with Gemini Nano",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f)
                            )
                        }
                    }

                    Text(
                        text = "Enable Notification access for Tap to Pay to log bank purchase alerts locally. If the toggle is restricted for sideloaded apps, tap App info → ⋮ → Allow restricted settings first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                    )

                    Button(
                        onClick = onOpenNotificationAccess,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.testTag("button_enable_notification_access")
                    ) {
                        Text("Turn on notification access")
                    }
                }
            }
        }

        // Active sync or Gemini Nano download banner
        if (syncProgressMessage != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("banner_sync_progress"),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_sparkle_monochrome),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = syncProgressMessage,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                    )
                }
            }
        } else if (aiStatus == AiParserStatus.DOWNLOADABLE && notificationAccessEnabled) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = cardBackground,
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sparkle_monochrome),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Gemini Nano is available for smart on-device parsing",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = onDownloadAiModel,
                        shape = RoundedCornerShape(50)
                    ) {
                        Text("Download")
                    }
                }
            }
        }

        // Monthly Spending Hero Card
        MonthlySpendingSummaryCard(
            monthLabel = monthLabel,
            transactions = monthTransactions,
            selectedWalletFilter = selectedWalletFilter,
            aiStatus = aiStatus,
            cardBackground = cardBackground,
            onPrevMonth = {
                if (selectedMonth == 1) {
                    selectedMonth = 12
                    selectedYear -= 1
                } else {
                    selectedMonth -= 1
                }
                selectedWalletFilter = null
                selectedCategoryFilter = null
            },
            onNextMonth = {
                if (selectedMonth == 12) {
                    selectedMonth = 1
                    selectedYear += 1
                } else {
                    selectedMonth += 1
                }
                selectedWalletFilter = null
                selectedCategoryFilter = null
            },
            onToggleWalletFilter = { wallet ->
                selectedWalletFilter = if (selectedWalletFilter == wallet) null else wallet
            }
        )

        // Category Filter Row + Manual Add Pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = { showAddSheet = true },
                shape = RoundedCornerShape(50),
                modifier = Modifier.testTag("button_add_manual_tx")
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add_monochrome),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Add")
            }

            FilterChip(
                selected = selectedCategoryFilter == null && selectedWalletFilter == null,
                onClick = {
                    selectedCategoryFilter = null
                    selectedWalletFilter = null
                },
                label = { Text("All") }
            )

            val presentCategories = remember(monthTransactions) {
                monthTransactions.map { it.category }.distinct()
            }
            presentCategories.forEach { category ->
                FilterChip(
                    selected = selectedCategoryFilter == category.name,
                    onClick = {
                        selectedCategoryFilter =
                            if (selectedCategoryFilter == category.name) null else category.name
                    },
                    label = { Text(category.displayName) }
                )
            }
        }

        // Transaction Feed grouped by Date
        if (filteredTransactions.isEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("empty_transactions_card"),
                shape = singleGroupShape(),
                color = cardBackground
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconBadge(
                        iconRes = R.drawable.ic_receipt_monochrome,
                        containerColor = MaterialTheme.colorScheme.primaryFixed,
                        contentColor = MaterialTheme.colorScheme.onPrimaryFixed
                    )
                    Text(
                        text = "No transactions in $monthLabel",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Tap-to-pay purchase notifications from tracked apps will appear here automatically, or tap Add to log one manually.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val grouped = remember(filteredTransactions) {
                groupTransactionsByDay(filteredTransactions)
            }
            grouped.forEach { (dayHeading, items) ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SectionHeader(dayHeading)
                    items.forEachIndexed { index, tx ->
                        TransactionRow(
                            tx = tx,
                            shape = groupItemShape(index, items.size),
                            cardBackground = cardBackground,
                            onClick = { editingTransaction = tx }
                        )
                    }
                }
            }
        }
    }

    editingTransaction?.let { currentTx ->
        TransactionEditSheet(
            initial = currentTx,
            canReparseWithAi = aiStatus == AiParserStatus.READY &&
                (!currentTx.rawTitle.isNullOrBlank() || !currentTx.rawBody.isNullOrBlank()),
            onDismiss = { editingTransaction = null },
            onSave = { updated ->
                onUpdateTransaction(updated)
                editingTransaction = null
            },
            onDelete = {
                onDeleteTransaction(currentTx.id)
                editingTransaction = null
            },
            onReparse = {
                onReparseTransaction(currentTx)
                editingTransaction = null
            }
        )
    }

    if (showAddSheet) {
        AddManualTransactionSheet(
            onDismiss = { showAddSheet = false },
            onSave = { merchant, amountMinor, currency, category, note ->
                onAddManualTransaction(merchant, amountMinor, currency, category, note)
                showAddSheet = false
            }
        )
    }
}

@Composable
private fun MonthlySpendingSummaryCard(
    monthLabel: String,
    transactions: List<TransactionRecord>,
    selectedWalletFilter: String?,
    aiStatus: AiParserStatus,
    cardBackground: Color,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onToggleWalletFilter: (String) -> Unit
) {
    val totalsByCurrency = remember(transactions) {
        transactions
            .groupBy { it.currency }
            .mapValues { (_, list) -> list.sumOf { it.amountMinor } }
            .entries
            .sortedByDescending { it.value }
    }
    val primaryTotal = totalsByCurrency.firstOrNull()
    val secondaryTotals = totalsByCurrency.drop(1)

    val walletBreakdown = remember(transactions) {
        transactions
            .groupBy { it.walletLabel to it.currency }
            .mapValues { (_, list) -> list.sumOf { it.amountMinor } }
            .entries
            .sortedByDescending { it.value }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_monthly_summary"),
        shape = RoundedCornerShape(32.dp),
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Month navigation row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onPrevMonth)
                        .testTag("button_prev_month"),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = "Previous month",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Text(
                    text = monthLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onNextMonth)
                        .testTag("button_next_month"),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_right),
                            contentDescription = "Next month",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Primary spending total
            Text(
                text = primaryTotal?.let { formatMinorAmount(it.value, it.key) } ?: "EGP 0.00",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("text_monthly_total")
            )

            if (secondaryTotals.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    secondaryTotals.forEach { (currency, sum) ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ) {
                            Text(
                                text = formatMinorAmount(sum, currency),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            val txCountLabel = when (transactions.size) {
                0 -> "No spending recorded yet"
                1 -> "1 transaction"
                else -> "${transactions.size} transactions"
            }
            Text(
                text = "$txCountLabel · ${aiStatus.summary}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            // Per-wallet breakdown pills
            if (walletBreakdown.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    walletBreakdown.forEach { (key, sum) ->
                        val (wallet, currency) = key
                        val isSelected = selectedWalletFilter == wallet
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(role = Role.Button) { onToggleWalletFilter(wallet) },
                            shape = RoundedCornerShape(50),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHighest
                            },
                            contentColor = if (isSelected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        ) {
                            Text(
                                text = "$wallet · ${formatMinorAmount(sum, currency)}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionRow(
    tx: TransactionRecord,
    shape: Shape,
    cardBackground: Color,
    onClick: () -> Unit
) {
    val timeText = remember(tx.transactionTimeMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(tx.transactionTimeMs))
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("tx_row_${tx.id}"),
        shape = shape,
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconOrFallback(packageName = tx.sourcePackage)

            Spacer(modifier = Modifier.width(14.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = tx.merchant,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildString {
                    append(tx.category.displayName)
                    append(" · ")
                    append(tx.walletLabel)
                    if (!tx.cardLast4.isNullOrBlank()) {
                        append(" •")
                        append(tx.cardLast4)
                    }
                    append(" · ")
                    append(timeText)
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = tx.formattedAmount(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = when (tx.parseSource) {
                        ParseSource.AI -> MaterialTheme.colorScheme.primaryContainer
                        ParseSource.HEURISTIC -> MaterialTheme.colorScheme.secondaryContainer
                        ParseSource.MANUAL -> MaterialTheme.colorScheme.tertiaryContainer
                    },
                    contentColor = when (tx.parseSource) {
                        ParseSource.AI -> MaterialTheme.colorScheme.onPrimaryContainer
                        ParseSource.HEURISTIC -> MaterialTheme.colorScheme.onSecondaryContainer
                        ParseSource.MANUAL -> MaterialTheme.colorScheme.onTertiaryContainer
                    }
                ) {
                    Text(
                        text = tx.parseSource.label,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TransactionEditSheet(
    initial: TransactionRecord,
    canReparseWithAi: Boolean,
    onDismiss: () -> Unit,
    onSave: (TransactionRecord) -> Unit,
    onDelete: () -> Unit,
    onReparse: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var merchant by remember(initial.id) { mutableStateOf(initial.merchant) }
    var amountText by remember(initial.id) {
        mutableStateOf(
            String.format(Locale.US, "%.2f", initial.amountMinor / 100.0)
        )
    }
    var currency by remember(initial.id) { mutableStateOf(initial.currency) }
    var category by remember(initial.id) { mutableStateOf(initial.category) }
    var note by remember(initial.id) { mutableStateOf(initial.note.orEmpty()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Transaction details",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text("Merchant") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(2f)
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase(Locale.ROOT).take(3) },
                    label = { Text("Currency") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Category",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SpendingCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat.displayName) }
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                modifier = Modifier.fillMaxWidth()
            )

            if (!initial.rawTitle.isNullOrBlank() || !initial.rawBody.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Original notification (${initial.parseSource.label})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        if (!initial.rawTitle.isNullOrBlank()) {
                            Text(
                                text = initial.rawTitle,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        if (!initial.rawBody.isNullOrBlank()) {
                            Text(
                                text = initial.rawBody,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (canReparseWithAi) {
                FilledTonalButton(
                    onClick = onReparse,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sparkle_monochrome),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Re-parse with Gemini Nano")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("button_delete_tx")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_monochrome),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }

                Button(
                    onClick = {
                        val parsedMinor = amountText.replace(",", "").toDoubleOrNull()
                            ?.let { (it * 100.0).roundToLong() }
                            ?.takeIf { it > 0L }
                            ?: initial.amountMinor
                        onSave(
                            initial.copy(
                                merchant = merchant.trim().ifBlank { initial.merchant },
                                amountMinor = parsedMinor,
                                currency = currency.trim().ifBlank { "EGP" },
                                category = category,
                                note = note.trim().ifBlank { null }
                            )
                        )
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("button_save_tx")
                ) {
                    Text("Save")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddManualTransactionSheet(
    onDismiss: () -> Unit,
    onSave: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var merchant by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("EGP") }
    var category by remember { mutableStateOf(SpendingCategory.OTHER) }
    var note by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Add transaction",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text("Merchant") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("input_manual_merchant")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = { Text("Amount") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(2f)
                        .testTag("input_manual_amount")
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase(Locale.ROOT).take(3) },
                    label = { Text("Currency") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Category",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SpendingCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat.displayName) }
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("Note (optional)") },
                modifier = Modifier.fillMaxWidth()
            )

            val parsedMinor = amountText.replace(",", "").toDoubleOrNull()
                ?.let { (it * 100.0).roundToLong() }
                ?.takeIf { it > 0L }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(50)) {
                    Text("Cancel")
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    enabled = merchant.isNotBlank() && parsedMinor != null,
                    onClick = {
                        val minor = parsedMinor ?: return@Button
                        onSave(
                            merchant.trim(),
                            minor,
                            currency.trim().ifBlank { "EGP" },
                            category,
                            note.trim().ifBlank { null }
                        )
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("button_confirm_manual_tx")
                ) {
                    Text("Add")
                }
            }
        }
    }
}

private fun groupTransactionsByDay(
    transactions: List<TransactionRecord>
): List<Pair<String, List<TransactionRecord>>> {
    val todayCal = Calendar.getInstance()
    val yesterdayCal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val dayFmt = SimpleDateFormat("EEE, MMM d", Locale.getDefault())

    val groups = LinkedHashMap<String, MutableList<TransactionRecord>>()
    for (tx in transactions) {
        val txCal = Calendar.getInstance().apply { timeInMillis = tx.transactionTimeMs }
        val heading = when {
            isSameDay(txCal, todayCal) -> "Today"
            isSameDay(txCal, yesterdayCal) -> "Yesterday"
            else -> dayFmt.format(Date(tx.transactionTimeMs))
        }
        groups.getOrPut(heading) { mutableListOf() }.add(tx)
    }
    return groups.entries.map { it.key to it.value }
}

private fun isSameDay(a: Calendar, b: Calendar): Boolean {
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
