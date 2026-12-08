package com.wallet.shortcut.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wallet.shortcut.R
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.data.formatMinorAmount
import com.wallet.shortcut.data.minorToPlainDecimal
import com.wallet.shortcut.data.parseAmountToMinor
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityTabContent(
    transactions: List<TransactionRecord>,
    selectedMonth: YearMonth,
    defaultCurrency: String,
    notificationAccessEnabled: Boolean,
    aiStatus: AiParserStatus,
    syncProgressMessage: String?,
    cardBackground: Color,
    onSelectMonth: (YearMonth) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onDownloadAiModel: () -> Unit,
    onAddManualTransaction: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit,
    onUpdateTransaction: (TransactionRecord) -> Unit,
    onDeleteTransaction: (Long) -> Unit,
    onReparseTransaction: (TransactionRecord) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    header: @Composable () -> Unit = {}
) {
    val zone = remember { ZoneId.systemDefault() }
    val locale = LocalConfiguration.current.locales[0]
    // Re-evaluated on every resume so "Today"/"Yesterday" never go stale across midnight.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val today = remember(lifecycleState, transactions) { LocalDate.now(zone) }

    var selectedWalletFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCategoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    // Only the id is saved; the record is looked up again after recreation / process death.
    var editingTransactionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showAddSheet by rememberSaveable { mutableStateOf(false) }
    val editingTransaction = remember(transactions, editingTransactionId) {
        editingTransactionId?.let { id -> transactions.firstOrNull { it.id == id } }
    }

    // The ViewModel loads only the selected month from the database.
    val monthTransactions = transactions

    val filteredTransactions = remember(monthTransactions, selectedWalletFilter, selectedCategoryFilter) {
        monthTransactions.filter { tx ->
            val matchesWallet = selectedWalletFilter == null || tx.walletLabel == selectedWalletFilter
            val matchesCategory = selectedCategoryFilter == null || tx.category.name == selectedCategoryFilter
            matchesWallet && matchesCategory
        }
    }

    val monthLabel = remember(selectedMonth, locale) {
        UiDateFormats.formatter("MMMM yyyy", locale).format(selectedMonth)
    }

    val todayLabel = stringResource(R.string.today)
    val yesterdayLabel = stringResource(R.string.yesterday)
    val grouped = remember(filteredTransactions, today, locale, zone, todayLabel, yesterdayLabel) {
        groupTransactionsByDay(filteredTransactions, today, zone, locale, todayLabel, yesterdayLabel)
    }
    val presentCategories = remember(monthTransactions) {
        monthTransactions.map { it.category }.distinct()
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("activity_tab_content"),
        state = listState,
        contentPadding = contentPadding
    ) {
        item(key = "header", contentType = "header") { header() }

        // Notification Access onboarding prompt
        if (!notificationAccessEnabled) {
            item(key = "notification_access", contentType = "banner") {
                Box(modifier = Modifier.padding(bottom = BLOCK_SPACING)) {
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
                                        text = stringResource(R.string.auto_track_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = stringResource(R.string.auto_track_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f)
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.auto_track_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.88f)
                            )

                            Button(
                                onClick = onOpenNotificationAccess,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.testTag("button_enable_notification_access")
                            ) {
                                Text(stringResource(R.string.turn_on_notification_access))
                            }
                        }
                    }
                }
            }
        }

        // Active sync or Gemini Nano download banner
        if (syncProgressMessage != null) {
            item(key = "sync_banner", contentType = "banner") {
                Box(modifier = Modifier.padding(bottom = BLOCK_SPACING)) {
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
                }
            }
        } else if (aiStatus == AiParserStatus.DOWNLOADABLE && notificationAccessEnabled) {
            item(key = "download_banner", contentType = "banner") {
                Box(modifier = Modifier.padding(bottom = BLOCK_SPACING)) {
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
                                text = stringResource(R.string.gemini_available),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            FilledTonalButton(
                                onClick = onDownloadAiModel,
                                shape = RoundedCornerShape(50)
                            ) {
                                Text(stringResource(R.string.download))
                            }
                        }
                    }
                }
            }
        }

        // Monthly Spending Hero Card
        item(key = "summary", contentType = "summary") {
            Box(modifier = Modifier.padding(bottom = BLOCK_SPACING)) {
                MonthlySpendingSummaryCard(
                    monthLabel = monthLabel,
                    transactions = monthTransactions,
                    selectedWalletFilter = selectedWalletFilter,
                    aiStatus = aiStatus,
                    cardBackground = cardBackground,
                    defaultCurrency = defaultCurrency,
                    onPrevMonth = {
                        onSelectMonth(selectedMonth.minusMonths(1))
                        selectedWalletFilter = null
                        selectedCategoryFilter = null
                    },
                    onNextMonth = {
                        onSelectMonth(selectedMonth.plusMonths(1))
                        selectedWalletFilter = null
                        selectedCategoryFilter = null
                    },
                    onToggleWalletFilter = { wallet ->
                        selectedWalletFilter = if (selectedWalletFilter == wallet) null else wallet
                    }
                )
            }
        }

        // Category Filter Row + Manual Add Pill
        item(key = "filters", contentType = "filters") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = BLOCK_SPACING)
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
                    Text(stringResource(R.string.add))
                }

                FilterChip(
                    selected = selectedCategoryFilter == null && selectedWalletFilter == null,
                    onClick = {
                        selectedCategoryFilter = null
                        selectedWalletFilter = null
                    },
                    label = { Text(stringResource(R.string.filter_all)) }
                )

                presentCategories.forEach { category ->
                    FilterChip(
                        selected = selectedCategoryFilter == category.name,
                        onClick = {
                            selectedCategoryFilter =
                                if (selectedCategoryFilter == category.name) null else category.name
                        },
                        label = { Text(stringResource(category.labelRes)) }
                    )
                }
            }
        }

        // Transaction Feed grouped by Date
        if (filteredTransactions.isEmpty()) {
            item(key = "empty", contentType = "empty") {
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
                            text = stringResource(R.string.no_transactions_in, monthLabel),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.no_transactions_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            grouped.forEach { (dayHeading, items) ->
                item(key = "day:$dayHeading", contentType = "day_header") {
                    SectionHeader(dayHeading)
                }
                itemsIndexed(
                    items = items,
                    key = { _, tx -> tx.id },
                    contentType = { _, _ -> "transaction_row" }
                ) { index, tx ->
                    Box(
                        modifier = Modifier.padding(
                            top = 3.dp,
                            bottom = if (index == items.lastIndex) BLOCK_SPACING else 0.dp
                        )
                    ) {
                        TransactionRow(
                            tx = tx,
                            shape = groupItemShape(index, items.size),
                            cardBackground = cardBackground,
                            locale = locale,
                            zone = zone,
                            onClick = { editingTransactionId = tx.id }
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
            onDismiss = { editingTransactionId = null },
            onSave = { updated ->
                onUpdateTransaction(updated)
                editingTransactionId = null
            },
            onDelete = {
                onDeleteTransaction(currentTx.id)
                editingTransactionId = null
            },
            onReparse = {
                onReparseTransaction(currentTx)
                editingTransactionId = null
            }
        )
    }

    if (showAddSheet) {
        AddManualTransactionSheet(
            defaultCurrency = defaultCurrency,
            onDismiss = { showAddSheet = false },
            onSave = { merchant, amountMinor, currency, category, note ->
                onAddManualTransaction(merchant, amountMinor, currency, category, note)
                showAddSheet = false
            }
        )
    }
}

private val BLOCK_SPACING = 16.dp

/** 36dp visual circle inside a 48dp touch target (accessibility minimum). */
@Composable
private fun MonthNavButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    iconSize: Dp,
    tag: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.size(36.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHighest
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(iconSize)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthlySpendingSummaryCard(
    monthLabel: String,
    transactions: List<TransactionRecord>,
    selectedWalletFilter: String?,
    aiStatus: AiParserStatus,
    cardBackground: Color,
    defaultCurrency: String,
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
                MonthNavButton(
                    iconRes = R.drawable.ic_arrow_back,
                    contentDescription = stringResource(R.string.cd_previous_month),
                    iconSize = 18.dp,
                    tag = "button_prev_month",
                    onClick = onPrevMonth
                )

                Text(
                    text = monthLabel,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                MonthNavButton(
                    iconRes = R.drawable.ic_chevron_right,
                    contentDescription = stringResource(R.string.cd_next_month),
                    iconSize = 20.dp,
                    tag = "button_next_month",
                    onClick = onNextMonth
                )
            }

            // Primary spending total
            Text(
                text = primaryTotal?.let { formatMinorAmount(it.value, it.key) } ?: formatMinorAmount(0L, defaultCurrency),
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("text_monthly_total")
            )

            if (secondaryTotals.isNotEmpty()) {
                // Wraps instead of overflowing when several currencies were used this month
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                0 -> stringResource(R.string.no_spending_yet)
                else -> pluralStringResource(R.plurals.transaction_count, transactions.size, transactions.size)
            }
            Text(
                text = "$txCountLabel · ${stringResource(aiStatus.summaryRes)}",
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
    locale: Locale,
    zone: ZoneId,
    onClick: () -> Unit
) {
    val timeText = remember(tx.transactionTimeMs, locale, zone) {
        UiDateFormats.formatter("HH:mm", locale).format(Instant.ofEpochMilli(tx.transactionTimeMs).atZone(zone))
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
                    append(stringResource(tx.category.labelRes))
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
                        text = stringResource(tx.parseSource.labelRes),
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
    val sheetState = rememberFullHeightSheetState()
    var merchant by rememberSaveable(initial.id) { mutableStateOf(initial.merchant) }
    var amountText by rememberSaveable(initial.id) {
        mutableStateOf(
            minorToPlainDecimal(initial.amountMinor, initial.currency)
        )
    }
    var currency by rememberSaveable(initial.id) { mutableStateOf(initial.currency) }
    var category by rememberSaveable(initial.id) { mutableStateOf(initial.category) }
    var note by rememberSaveable(initial.id) { mutableStateOf(initial.note.orEmpty()) }
    var confirmDelete by rememberSaveable(initial.id) { mutableStateOf(false) }
    val parsedMinor = remember(amountText, currency) { parseAmountToMinor(amountText, currency) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.transaction_details),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(stringResource(R.string.field_merchant)) },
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
                    label = { Text(stringResource(R.string.field_amount)) },
                    singleLine = true,
                    isError = parsedMinor == null,
                    supportingText = if (parsedMinor == null) {
                        { Text(stringResource(R.string.error_invalid_amount)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(2f)
                        .testTag("input_edit_amount")
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase(Locale.ROOT).take(3) },
                    label = { Text(stringResource(R.string.field_currency)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = stringResource(R.string.field_category),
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
                        label = { Text(stringResource(cat.labelRes)) }
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.field_note)) },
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
                            text = stringResource(R.string.original_notification, stringResource(initial.parseSource.labelRes)),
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
                    Text(stringResource(R.string.reparse_with_gemini))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.testTag("button_delete_tx")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete_monochrome),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }

                Button(
                    enabled = parsedMinor != null,
                    onClick = {
                        val minor = parsedMinor ?: return@Button
                        val edited = initial.copy(
                            merchant = merchant.trim().ifBlank { initial.merchant },
                            amountMinor = minor,
                            currency = currency.trim().ifBlank { initial.currency },
                            category = category,
                            note = note.trim().ifBlank { null }
                        )
                        onSave(edited.markUserEditedIfChanged(initial))
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("button_save_tx")
                ) {
                    Text(stringResource(R.string.save))
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_transaction_title)) },
            text = { Text(stringResource(R.string.delete_transaction_body, initial.merchant, initial.formattedAmount())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                    modifier = Modifier.testTag("button_confirm_delete_tx")
                ) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

/**
 * Hand-corrected fields are marked [ParseSource.MANUAL] so a later "Re-parse local transactions"
 * run never overwrites them. Note-only edits keep the original source.
 */
internal fun TransactionRecord.markUserEditedIfChanged(original: TransactionRecord): TransactionRecord {
    val coreChanged = merchant != original.merchant ||
        amountMinor != original.amountMinor ||
        currency != original.currency ||
        category != original.category
    return if (coreChanged && parseSource != ParseSource.MANUAL) copy(parseSource = ParseSource.MANUAL) else this
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AddManualTransactionSheet(
    defaultCurrency: String,
    onDismiss: () -> Unit,
    onSave: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit
) {
    val sheetState = rememberFullHeightSheetState()
    var merchant by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf(defaultCurrency) }
    var category by rememberSaveable { mutableStateOf(SpendingCategory.OTHER) }
    var note by rememberSaveable { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.add_transaction),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text(stringResource(R.string.field_merchant)) },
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
                    label = { Text(stringResource(R.string.field_amount)) },
                    singleLine = true,
                    isError = amountText.isNotBlank() && parseAmountToMinor(amountText, currency) == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(2f)
                        .testTag("input_manual_amount")
                )
                OutlinedTextField(
                    value = currency,
                    onValueChange = { currency = it.uppercase(Locale.ROOT).take(3) },
                    label = { Text(stringResource(R.string.field_currency)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = stringResource(R.string.field_category),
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
                        label = { Text(stringResource(cat.labelRes)) }
                    )
                }
            }

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text(stringResource(R.string.field_note)) },
                modifier = Modifier.fillMaxWidth()
            )

            val parsedMinor = remember(amountText, currency) { parseAmountToMinor(amountText, currency) }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(50)) {
                    Text(stringResource(R.string.cancel))
                }
                Spacer(modifier = Modifier.width(10.dp))
                Button(
                    enabled = merchant.isNotBlank() && parsedMinor != null,
                    onClick = {
                        val minor = parsedMinor ?: return@Button
                        onSave(
                            merchant.trim(),
                            minor,
                            currency.trim().ifBlank { defaultCurrency },
                            category,
                            note.trim().ifBlank { null }
                        )
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.testTag("button_confirm_manual_tx")
                ) {
                    Text(stringResource(R.string.add))
                }
            }
        }
    }
}

internal fun groupTransactionsByDay(
    transactions: List<TransactionRecord>,
    today: LocalDate,
    zone: ZoneId,
    locale: Locale,
    todayLabel: String,
    yesterdayLabel: String
): List<Pair<String, List<TransactionRecord>>> {
    val yesterday = today.minusDays(1)
    val dayFormatter = UiDateFormats.formatter("EEE, MMM d", locale)

    val groups = LinkedHashMap<String, MutableList<TransactionRecord>>()
    for (tx in transactions) {
        val date = Instant.ofEpochMilli(tx.transactionTimeMs).atZone(zone).toLocalDate()
        val heading = when (date) {
            today -> todayLabel
            yesterday -> yesterdayLabel
            else -> dayFormatter.format(date)
        }
        groups.getOrPut(heading) { mutableListOf() }.add(tx)
    }
    return groups.entries.map { it.key to it.value }
}

/** Modal sheet state that opens straight to full height (no half-expanded stop). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberFullHeightSheetState() =
    rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
