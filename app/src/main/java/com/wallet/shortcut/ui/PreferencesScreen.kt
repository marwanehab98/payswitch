package com.wallet.shortcut.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.wallet.shortcut.DiscoveredWalletApp
import com.wallet.shortcut.R
import com.wallet.shortcut.SwitchTarget
import com.wallet.shortcut.WalletDiscoveryRepository
import com.wallet.shortcut.data.AiParserStatus
import com.wallet.shortcut.data.ParseSource
import com.wallet.shortcut.data.ParsedTransactionCandidate
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.SpendingCategory
import com.wallet.shortcut.data.TrackableAppOption
import com.wallet.shortcut.data.TransactionRecord
import com.wallet.shortcut.parser.TestParseResult
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

enum class WalletTab(
    val label: String,
    val headerTitle: String,
    @param:DrawableRes val iconRes: Int,
    val tag: String
) {
    WALLET("Home", "Tap to Pay", R.drawable.ic_wallet_monochrome, "tab_wallet"),
    ACTIVITY("Activity", "Activity", R.drawable.ic_receipt_monochrome, "tab_activity"),
    SETTINGS("Settings", "Settings", R.drawable.ic_settings_monochrome, "tab_settings")
}

private enum class SubScreen {
    NONE,
    MANAGE_WALLETS,
    TRACKED_APPS,
    RAW_NOTIFICATIONS
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PreferencesScreen(
    selectedTarget: SwitchTarget,
    walletApps: List<DiscoveredWalletApp>,
    onSelectTarget: (SwitchTarget) -> Unit,
    onOpenNow: () -> Unit,
    onOpenWalletApp: (String) -> Unit,
    onToggleWalletApp: (String, Boolean) -> Unit,
    transactions: List<TransactionRecord> = emptyList(),
    rawNotifications: List<RawNotificationRecord> = emptyList(),
    trackableApps: List<TrackableAppOption> = emptyList(),
    notificationAccessEnabled: Boolean = false,
    aiStatus: AiParserStatus = AiParserStatus.CHECKING,
    aiStatusDetail: String? = null,
    aiParserEnabled: Boolean = true,
    syncProgressMessage: String? = null,
    heuristicCount: Int = transactions.count {
        it.parseSource == ParseSource.HEURISTIC && (!it.rawTitle.isNullOrBlank() || !it.rawBody.isNullOrBlank())
    },
    onOpenNotificationAccess: () -> Unit = {},
    onToggleTrackedApp: (String, Boolean) -> Unit = { _, _ -> },
    onToggleAiParser: (Boolean) -> Unit = {},
    onDownloadAiModel: () -> Unit = {},
    onReparseAllLocal: () -> Unit = {},
    onExportCsv: () -> Unit = {},
    onAddManualTransaction: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit = { _, _, _, _, _ -> },
    onUpdateTransaction: (TransactionRecord) -> Unit = {},
    onDeleteTransaction: (Long) -> Unit = {},
    onReparseTransaction: (TransactionRecord) -> Unit = {},
    onTestParse: suspend (appLabel: String, title: String, body: String) -> TestParseResult = { _, _, _ ->
        TestParseResult(
            candidate = ParsedTransactionCandidate(isTransaction = false),
            source = ParseSource.HEURISTIC,
            diagnostic = "Not connected"
        )
    }
) {
    var activeTab by rememberSaveable { mutableStateOf(WalletTab.WALLET) }
    var activeSubScreen by rememberSaveable { mutableStateOf(SubScreen.NONE) }
    val darkTheme = isSystemInDarkTheme()
    val motionScheme = MaterialTheme.motionScheme
    val uiScope = rememberCoroutineScope()

    val subScreenBackProgress = remember { Animatable(0f) }
    var subScreenSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    val tabBackProgress = remember { Animatable(0f) }
    var tabSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    // Finger-tracking predictive back from Settings sub-screens -> Settings
    PredictiveBackHandler(enabled = activeSubScreen != SubScreen.NONE) { progress ->
        try {
            progress.collect { backEvent ->
                subScreenSwipeEdge = backEvent.swipeEdge
                subScreenBackProgress.snapTo(backEvent.progress)
            }
            activeSubScreen = SubScreen.NONE
            subScreenBackProgress.snapTo(0f)
        } catch (e: CancellationException) {
            uiScope.launch {
                subScreenBackProgress.animateTo(0f, motionScheme.fastSpatialSpec())
            }
            throw e
        }
    }

    // Finger-tracking predictive back from Activity or Settings tab -> Home tab
    PredictiveBackHandler(enabled = activeSubScreen == SubScreen.NONE && activeTab != WalletTab.WALLET) { progress ->
        try {
            progress.collect { backEvent ->
                tabSwipeEdge = backEvent.swipeEdge
                tabBackProgress.snapTo(backEvent.progress)
            }
            activeTab = WalletTab.WALLET
            tabBackProgress.snapTo(0f)
        } catch (e: CancellationException) {
            uiScope.launch {
                tabBackProgress.animateTo(0f, motionScheme.fastSpatialSpec())
            }
            throw e
        }
    }

    // System wallpaper-tinted canvas matching Pixel Settings / Essentials
    val pageBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBackground = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        val peekProgress = subScreenBackProgress.value
        // Reveal underlying Settings screen live during predictive back swipe from any sub-screen
        if (activeSubScreen != SubScreen.NONE && peekProgress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scale = 0.94f + 0.06f * peekProgress
                        scaleX = scale
                        scaleY = scale
                    }
            ) {
                MainTabbedScreen(
                    activeTab = activeTab,
                    selectedTarget = selectedTarget,
                    walletApps = walletApps,
                    transactions = transactions,
                    rawNotifications = rawNotifications,
                    trackableApps = trackableApps,
                    notificationAccessEnabled = notificationAccessEnabled,
                    aiStatus = aiStatus,
                    aiStatusDetail = aiStatusDetail,
                    aiParserEnabled = aiParserEnabled,
                    syncProgressMessage = syncProgressMessage,
                    heuristicCount = heuristicCount,
                    pageBackground = pageBackground,
                    cardBackground = cardBackground,
                    onSelectTab = { activeTab = it },
                    onSelectTarget = onSelectTarget,
                    onOpenNow = onOpenNow,
                    onOpenWalletApp = onOpenWalletApp,
                    onOpenSubScreen = { activeSubScreen = it },
                    onOpenNotificationAccess = onOpenNotificationAccess,
                    onToggleAiParser = onToggleAiParser,
                    onDownloadAiModel = onDownloadAiModel,
                    onReparseAllLocal = onReparseAllLocal,
                    onExportCsv = onExportCsv,
                    onAddManualTransaction = onAddManualTransaction,
                    onUpdateTransaction = onUpdateTransaction,
                    onDeleteTransaction = onDeleteTransaction,
                    onReparseTransaction = onReparseTransaction
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.22f * (1f - peekProgress)))
                )
            }
        }

        AnimatedContent(
            targetState = activeSubScreen,
            transitionSpec = {
                if (targetState != SubScreen.NONE) {
                    (slideInHorizontally(motionScheme.fastSpatialSpec()) { it / 3 } +
                        fadeIn(motionScheme.fastEffectsSpec())) togetherWith
                        (slideOutHorizontally(motionScheme.fastSpatialSpec()) { -it / 6 } +
                            fadeOut(motionScheme.fastEffectsSpec()))
                } else {
                    (slideInHorizontally(motionScheme.fastSpatialSpec()) { -it / 6 } +
                        fadeIn(motionScheme.fastEffectsSpec())) togetherWith
                        (slideOutHorizontally(motionScheme.fastSpatialSpec()) { it / 3 } +
                            fadeOut(motionScheme.fastEffectsSpec()))
                }
            },
            label = "screen_route"
        ) { subScreen ->
            if (subScreen != SubScreen.NONE) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = subScreenBackProgress.value
                            if (p > 0f) {
                                val scale = 1f - 0.10f * p
                                scaleX = scale
                                scaleY = scale
                                val direction = if (subScreenSwipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                                translationX = direction * 28.dp.toPx() * p
                                shape = RoundedCornerShape((p * 28f).dp)
                                clip = true
                            }
                        }
                ) {
                    when (subScreen) {
                        SubScreen.MANAGE_WALLETS -> ManageWalletAppsScreen(
                            walletApps = walletApps,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onToggleWalletApp = onToggleWalletApp
                        )

                        SubScreen.TRACKED_APPS -> TrackedAppsSubScreen(
                            apps = trackableApps,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onToggleTracked = onToggleTrackedApp
                        )

                        SubScreen.RAW_NOTIFICATIONS -> RawNotificationsSubScreen(
                            rawNotifications = rawNotifications,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onTestParse = onTestParse
                        )

                        SubScreen.NONE -> Unit
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = tabBackProgress.value
                            if (p > 0f) {
                                val scale = 1f - 0.05f * p
                                scaleX = scale
                                scaleY = scale
                                val direction = if (tabSwipeEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                                translationX = direction * 20.dp.toPx() * p
                                alpha = 1f - 0.15f * p
                            }
                        }
                ) {
                    MainTabbedScreen(
                        activeTab = activeTab,
                        selectedTarget = selectedTarget,
                        walletApps = walletApps,
                        transactions = transactions,
                        rawNotifications = rawNotifications,
                        trackableApps = trackableApps,
                        notificationAccessEnabled = notificationAccessEnabled,
                        aiStatus = aiStatus,
                        aiStatusDetail = aiStatusDetail,
                        aiParserEnabled = aiParserEnabled,
                        syncProgressMessage = syncProgressMessage,
                        heuristicCount = heuristicCount,
                        pageBackground = pageBackground,
                        cardBackground = cardBackground,
                        onSelectTab = { activeTab = it },
                        onSelectTarget = onSelectTarget,
                        onOpenNow = onOpenNow,
                        onOpenWalletApp = onOpenWalletApp,
                        onOpenSubScreen = { activeSubScreen = it },
                        onOpenNotificationAccess = onOpenNotificationAccess,
                        onToggleAiParser = onToggleAiParser,
                        onDownloadAiModel = onDownloadAiModel,
                        onReparseAllLocal = onReparseAllLocal,
                        onExportCsv = onExportCsv,
                        onAddManualTransaction = onAddManualTransaction,
                        onUpdateTransaction = onUpdateTransaction,
                        onDeleteTransaction = onDeleteTransaction,
                        onReparseTransaction = onReparseTransaction
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MainTabbedScreen(
    activeTab: WalletTab,
    selectedTarget: SwitchTarget,
    walletApps: List<DiscoveredWalletApp>,
    transactions: List<TransactionRecord>,
    rawNotifications: List<RawNotificationRecord>,
    trackableApps: List<TrackableAppOption>,
    notificationAccessEnabled: Boolean,
    aiStatus: AiParserStatus,
    aiStatusDetail: String?,
    aiParserEnabled: Boolean,
    syncProgressMessage: String?,
    heuristicCount: Int,
    pageBackground: Color,
    cardBackground: Color,
    onSelectTab: (WalletTab) -> Unit,
    onSelectTarget: (SwitchTarget) -> Unit,
    onOpenNow: () -> Unit,
    onOpenWalletApp: (String) -> Unit,
    onOpenSubScreen: (SubScreen) -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onToggleAiParser: (Boolean) -> Unit,
    onDownloadAiModel: () -> Unit,
    onReparseAllLocal: () -> Unit,
    onExportCsv: () -> Unit,
    onAddManualTransaction: (merchant: String, amountMinor: Long, currency: String, category: SpendingCategory, note: String?) -> Unit,
    onUpdateTransaction: (TransactionRecord) -> Unit,
    onDeleteTransaction: (Long) -> Unit,
    onReparseTransaction: (TransactionRecord) -> Unit
) {
    val motionScheme = MaterialTheme.motionScheme

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 28.dp, bottom = 116.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Centered expressive header
            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn(motionScheme.fastEffectsSpec()) togetherWith
                        fadeOut(motionScheme.fastEffectsSpec())
                },
                label = "header_title"
            ) { tab ->
                Text(
                    text = tab.headerTitle,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp)
                )
            }

            AnimatedContent(
                targetState = activeTab,
                transitionSpec = {
                    fadeIn(motionScheme.defaultEffectsSpec()) togetherWith
                        fadeOut(motionScheme.fastEffectsSpec())
                },
                label = "tab_content"
            ) { tab ->
                when (tab) {
                    WalletTab.WALLET -> WalletHomeTab(
                        selectedTarget = selectedTarget,
                        defaultWalletApp = walletApps.firstOrNull { it.isDefault },
                        visibleWalletApps = walletApps.filter { it.isVisible },
                        cardBackground = cardBackground,
                        onOpenNow = onOpenNow,
                        onOpenWalletApp = onOpenWalletApp
                    )

                    WalletTab.ACTIVITY -> ActivityTabContent(
                        transactions = transactions,
                        notificationAccessEnabled = notificationAccessEnabled,
                        aiStatus = aiStatus,
                        syncProgressMessage = syncProgressMessage,
                        cardBackground = cardBackground,
                        onOpenNotificationAccess = onOpenNotificationAccess,
                        onDownloadAiModel = onDownloadAiModel,
                        onAddManualTransaction = onAddManualTransaction,
                        onUpdateTransaction = onUpdateTransaction,
                        onDeleteTransaction = onDeleteTransaction,
                        onReparseTransaction = onReparseTransaction
                    )

                    WalletTab.SETTINGS -> WalletSettingsTab(
                        selectedTarget = selectedTarget,
                        totalWalletCount = walletApps.size,
                        visibleWalletCount = walletApps.count { it.isVisible },
                        trackedAppCount = trackableApps.count { it.isTracked },
                        rawNotificationCount = rawNotifications.size,
                        transactionCount = transactions.size,
                        notificationAccessEnabled = notificationAccessEnabled,
                        aiStatus = aiStatus,
                        aiStatusDetail = aiStatusDetail,
                        aiParserEnabled = aiParserEnabled,
                        heuristicCount = heuristicCount,
                        cardBackground = cardBackground,
                        onSelectTarget = onSelectTarget,
                        onOpenManageApps = { onOpenSubScreen(SubScreen.MANAGE_WALLETS) },
                        onOpenNotificationAccess = onOpenNotificationAccess,
                        onOpenTrackedApps = { onOpenSubScreen(SubScreen.TRACKED_APPS) },
                        onToggleAiParser = onToggleAiParser,
                        onDownloadAiModel = onDownloadAiModel,
                        onReparseAllLocal = onReparseAllLocal,
                        onOpenRawNotifications = { onOpenSubScreen(SubScreen.RAW_NOTIFICATIONS) },
                        onExportCsv = onExportCsv
                    )
                }
            }
        }

        // Subtle top gradient scrim so scrolling cards fade gracefully behind the status bar
        TopEdgeFadeScrim(
            pageBackground = pageBackground,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // Subtle gradient scrim so scrolling cards fade gracefully behind the floating dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(124.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            pageBackground.copy(alpha = 0.88f),
                            pageBackground
                        )
                    )
                )
        )

        // Floating Expressive Tab Bar + Quick-Switch Companion Button
        FloatingWalletDock(
            activeTab = activeTab,
            onSelectTab = onSelectTab,
            onQuickSwitch = onOpenNow,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        )
    }
}

@Composable
private fun WalletHomeTab(
    selectedTarget: SwitchTarget,
    defaultWalletApp: DiscoveredWalletApp?,
    visibleWalletApps: List<DiscoveredWalletApp>,
    cardBackground: Color,
    onOpenNow: () -> Unit,
    onOpenWalletApp: (String) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Dynamic-colored Material 3 Expressive Hero Card
        WalletHeroIllustrationCard(
            selectedTarget = selectedTarget,
            defaultWalletApp = defaultWalletApp,
            cardBackground = cardBackground
        )

        // Detected wallet apps (Google Wallet + installed NFC bank apps)
        if (visibleWalletApps.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SectionHeader("Wallet apps")

                visibleWalletApps.forEachIndexed { index, app ->
                    val subtitle = when {
                        app.isGoogleWallet -> "Passes, tickets & loyalty cards"
                        app.isPaymentCategory -> "Tap to pay wallet"
                        else -> "NFC app"
                    }
                    WalletAppRow(
                        app = app,
                        subtitle = subtitle,
                        shape = groupItemShape(index, visibleWalletApps.size),
                        cardBackground = cardBackground,
                        tag = "wallet_app_${app.packageName}",
                        onClick = { onOpenWalletApp(app.packageName) }
                    )
                }
            }
        }

        // Direct shortcut to default wallet system settings
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader("Default wallet")

            val switchSubtitle = when (selectedTarget) {
                SwitchTarget.NFC_PAYMENTS -> "Opens NFC → Contactless payments"
                SwitchTarget.DEFAULT_APPS -> "Opens Default apps → Default wallet app"
            }

            GroupedActionRow(
                title = "Switch default wallet",
                subtitle = switchSubtitle,
                iconRes = R.drawable.ic_nfc_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                trailingIconRes = R.drawable.ic_open_in_new,
                shape = singleGroupShape(),
                cardBackground = cardBackground,
                tag = "button_open_now",
                onClick = onOpenNow
            )
        }
    }
}

@Composable
private fun ManageWalletAppsScreen(
    walletApps: List<DiscoveredWalletApp>,
    pageBackground: Color,
    cardBackground: Color,
    onBack: () -> Unit,
    onToggleWalletApp: (String, Boolean) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Sub-page top bar with expressive circular tonal back button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onBack)
                        .testTag("button_manage_back"),
                    shape = CircleShape,
                    color = cardBackground,
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = "Back",
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column {
                    Text(
                        text = "Manage wallet apps",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Choose which detected apps appear on the Home tab",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (walletApps.isEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("empty_wallet_apps"),
                    shape = singleGroupShape(),
                    color = cardBackground
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconBadge(
                            iconRes = R.drawable.ic_wallet_monochrome,
                            containerColor = MaterialTheme.colorScheme.primaryFixed,
                            contentColor = MaterialTheme.colorScheme.onPrimaryFixed
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "No wallet apps found",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Installed bank Tap to Pay apps and Google Wallet will appear here automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SectionHeader("Installed NFC & wallet apps")

                    walletApps.forEachIndexed { index, app ->
                        val baseSubtitle = when {
                            app.isGoogleWallet -> "Google Wallet · Passes & tickets"
                            app.isPaymentCategory -> "Payment wallet"
                            else -> "NFC service"
                        }
                        val subtitle = if (app.isDefault) "$baseSubtitle · Default" else baseSubtitle
                        ManageWalletAppToggleRow(
                            app = app,
                            subtitle = subtitle,
                            shape = groupItemShape(index, walletApps.size),
                            cardBackground = cardBackground,
                            onToggle = { visible -> onToggleWalletApp(app.packageName, visible) }
                        )
                    }
                }
            }
        }

        TopEdgeFadeScrim(
            pageBackground = pageBackground,
            modifier = Modifier.align(Alignment.TopCenter)
        )
        BottomEdgeFadeScrim(
            pageBackground = pageBackground,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

@Composable
private fun WalletHeroIllustrationCard(
    selectedTarget: SwitchTarget,
    defaultWalletApp: DiscoveredWalletApp?,
    cardBackground: Color
) {
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val tertiaryFixed = MaterialTheme.colorScheme.tertiaryFixed
    val secondaryContainer = MaterialTheme.colorScheme.secondaryContainer
    val primaryFixed = MaterialTheme.colorScheme.primaryFixed

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hero_wallet_card"),
        shape = RoundedCornerShape(32.dp),
        color = cardBackground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f

                    drawCircle(
                        color = primaryContainer.copy(alpha = 0.45f),
                        radius = size.minDimension * 0.46f,
                        center = Offset(cx - 26.dp.toPx(), cy + 6.dp.toPx())
                    )
                    drawCircle(
                        color = secondaryContainer.copy(alpha = 0.50f),
                        radius = size.minDimension * 0.30f,
                        center = Offset(cx + 58.dp.toPx(), cy - 22.dp.toPx())
                    )

                    val cardW = 196.dp.toPx()
                    val cardH = 122.dp.toPx()
                    val cardCorner = CornerRadius(22.dp.toPx(), 22.dp.toPx())

                    rotate(degrees = -9f, pivot = Offset(cx, cy + 12.dp.toPx())) {
                        drawRoundRect(
                            color = tertiaryFixed.copy(alpha = 0.88f),
                            topLeft = Offset(cx - cardW / 2f - 8.dp.toPx(), cy - cardH / 2f - 6.dp.toPx()),
                            size = Size(cardW, cardH),
                            cornerRadius = cardCorner
                        )
                    }

                    rotate(degrees = 3f, pivot = Offset(cx, cy)) {
                        val left = cx - cardW / 2f + 4.dp.toPx()
                        val top = cy - cardH / 2f + 8.dp.toPx()

                        drawRoundRect(
                            brush = Brush.linearGradient(
                                colors = listOf(primary, primaryContainer),
                                start = Offset(left, top),
                                end = Offset(left + cardW, top + cardH)
                            ),
                            topLeft = Offset(left, top),
                            size = Size(cardW, cardH),
                            cornerRadius = cardCorner
                        )

                        drawRoundRect(
                            color = primaryFixed.copy(alpha = 0.92f),
                            topLeft = Offset(left + 20.dp.toPx(), top + 24.dp.toPx()),
                            size = Size(30.dp.toPx(), 22.dp.toPx()),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )

                        val dotY = top + cardH - 26.dp.toPx()
                        for (i in 0 until 4) {
                            drawCircle(
                                color = onPrimary.copy(alpha = 0.72f),
                                radius = 3.2.dp.toPx(),
                                center = Offset(left + 24.dp.toPx() + i * 11.dp.toPx(), dotY)
                            )
                        }

                        val arcCenter = Offset(left + cardW - 34.dp.toPx(), top + 34.dp.toPx())
                        val stroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                        listOf(9.dp.toPx(), 16.dp.toPx(), 23.dp.toPx()).forEachIndexed { idx, r ->
                            drawArc(
                                color = onPrimary.copy(alpha = 0.92f - idx * 0.16f),
                                startAngle = -42f,
                                sweepAngle = 84f,
                                useCenter = false,
                                topLeft = Offset(arcCenter.x - r, arcCenter.y - r),
                                size = Size(r * 2f, r * 2f),
                                style = stroke
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (defaultWalletApp != null) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("hero_default_wallet_badge")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_nfc_monochrome),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Default · ${defaultWalletApp.label}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
            } else {
                Text(
                    text = "Tap to Pay Hub",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))
            }

            val activeBadgeText = when (selectedTarget) {
                SwitchTarget.NFC_PAYMENTS -> "Shortcut opens NFC & contactless payments"
                SwitchTarget.DEFAULT_APPS -> "Shortcut opens Default apps"
            }
            Text(
                text = activeBadgeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun WalletSettingsTab(
    selectedTarget: SwitchTarget,
    totalWalletCount: Int,
    visibleWalletCount: Int,
    trackedAppCount: Int,
    rawNotificationCount: Int,
    transactionCount: Int,
    notificationAccessEnabled: Boolean,
    aiStatus: AiParserStatus,
    aiStatusDetail: String?,
    aiParserEnabled: Boolean,
    heuristicCount: Int,
    cardBackground: Color,
    onSelectTarget: (SwitchTarget) -> Unit,
    onOpenManageApps: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenTrackedApps: () -> Unit,
    onToggleAiParser: (Boolean) -> Unit,
    onDownloadAiModel: () -> Unit,
    onReparseAllLocal: () -> Unit,
    onOpenRawNotifications: () -> Unit,
    onExportCsv: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Group 1: Destination selector
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader("Default destination")

            DestinationRow(
                title = "NFC & contactless payments",
                subtitle = "Opens NFC → Contactless payments",
                iconRes = R.drawable.ic_nfc_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                selected = selectedTarget == SwitchTarget.NFC_PAYMENTS,
                shape = topGroupShape(),
                cardBackground = cardBackground,
                tag = "option_nfc_payments",
                onClick = { onSelectTarget(SwitchTarget.NFC_PAYMENTS) }
            )

            DestinationRow(
                title = "Default apps",
                subtitle = "Opens Default apps → Default wallet app",
                iconRes = R.drawable.ic_apps_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                selected = selectedTarget == SwitchTarget.DEFAULT_APPS,
                shape = bottomGroupShape(),
                cardBackground = cardBackground,
                tag = "option_default_apps",
                onClick = { onSelectTarget(SwitchTarget.DEFAULT_APPS) }
            )
        }

        // Group 2: Manage wallet apps visibility sub-page
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader("Wallet apps")

            val countSubtitle = when (totalWalletCount) {
                0 -> "No NFC wallet apps detected yet"
                else -> "$visibleWalletCount of $totalWalletCount apps shown on home screen"
            }

            GroupedActionRow(
                title = "Manage wallet apps",
                subtitle = countSubtitle,
                iconRes = R.drawable.ic_wallet_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = singleGroupShape(),
                cardBackground = cardBackground,
                tag = "row_manage_wallet_apps",
                onClick = onOpenManageApps
            )
        }

        // Group 3: Spending tracker (offline notification capture + on-device Gemini Nano)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader("Spending tracker")

            val showDownloadRow = aiParserEnabled && aiStatus == AiParserStatus.DOWNLOADABLE
            val showReparseRow = !showDownloadRow && aiParserEnabled &&
                aiStatus == AiParserStatus.READY && heuristicCount > 0
            val totalTrackerRows = 5 + if (showDownloadRow || showReparseRow) 1 else 0
            var rowIndex = 0

            GroupedActionRow(
                title = "Notification access",
                subtitle = if (notificationAccessEnabled) {
                    "Enabled · Capturing alerts offline"
                } else {
                    "Not enabled · Tap to allow notification access"
                },
                iconRes = R.drawable.ic_notifications_monochrome,
                badgeContainer = if (notificationAccessEnabled) {
                    MaterialTheme.colorScheme.primaryFixed
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                badgeContent = if (notificationAccessEnabled) {
                    MaterialTheme.colorScheme.onPrimaryFixed
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                },
                trailingIconRes = R.drawable.ic_open_in_new,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_notification_access",
                onClick = onOpenNotificationAccess
            )

            GroupedActionRow(
                title = "Tracked apps",
                subtitle = when (trackedAppCount) {
                    0 -> "No apps selected yet"
                    1 -> "1 app tracked for purchase alerts"
                    else -> "$trackedAppCount apps tracked for purchase alerts"
                },
                iconRes = R.drawable.ic_apps_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_tracked_apps",
                onClick = onOpenTrackedApps
            )

            val aiSubtitle = if (aiStatus == AiParserStatus.UNAVAILABLE && !aiStatusDetail.isNullOrBlank()) {
                "${aiStatus.summary}\n$aiStatusDetail"
            } else {
                aiStatus.summary
            }

            GroupedToggleRow(
                title = "On-device AI (Gemini Nano)",
                subtitle = aiSubtitle,
                iconRes = R.drawable.ic_sparkle_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                checked = aiParserEnabled,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                rowTag = "row_ai_parser",
                switchTag = "switch_ai_parser",
                onCheckedChange = onToggleAiParser
            )

            if (showDownloadRow) {
                GroupedActionRow(
                    title = "Download Gemini Nano",
                    subtitle = "Install on-device model via AICore for smarter parsing",
                    iconRes = R.drawable.ic_download_monochrome,
                    badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                    badgeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                    trailingIconRes = R.drawable.ic_chevron_right,
                    shape = groupItemShape(rowIndex++, totalTrackerRows),
                    cardBackground = cardBackground,
                    tag = "row_download_ai",
                    onClick = onDownloadAiModel
                )
            } else if (showReparseRow) {
                GroupedActionRow(
                    title = "Re-parse local transactions with AI",
                    subtitle = "Upgrade $heuristicCount locally parsed transactions using Gemini Nano",
                    iconRes = R.drawable.ic_refresh_monochrome,
                    badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                    badgeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                    trailingIconRes = R.drawable.ic_chevron_right,
                    shape = groupItemShape(rowIndex++, totalTrackerRows),
                    cardBackground = cardBackground,
                    tag = "row_reparse_all_local",
                    onClick = onReparseAllLocal
                )
            }

            GroupedActionRow(
                title = "Captured notifications & test parser",
                subtitle = when (rawNotificationCount) {
                    0 -> "Inspect recent alerts or test Gemini Nano"
                    1 -> "1 recent notification · Test parser"
                    else -> "$rawNotificationCount recent notifications · Test parser"
                },
                iconRes = R.drawable.ic_receipt_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_raw_notifications",
                onClick = onOpenRawNotifications
            )

            GroupedActionRow(
                title = "Export transactions (CSV)",
                subtitle = when (transactionCount) {
                    0 -> "No saved transactions yet"
                    1 -> "1 transaction ready to export"
                    else -> "$transactionCount transactions ready to export"
                },
                iconRes = R.drawable.ic_download_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                trailingIconRes = R.drawable.ic_open_in_new,
                shape = groupItemShape(rowIndex, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_export_csv",
                onClick = onExportCsv
            )
        }

        // Group 4: Setup shortcuts
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader("Shortcuts")

            StaticInfoRow(
                title = "Quick Settings tile",
                subtitle = "Tap to open your default wallet · Long-press to open Tap to Pay",
                iconRes = R.drawable.ic_wallet_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                shape = topGroupShape(),
                cardBackground = cardBackground
            )

            StaticInfoRow(
                title = "Lock screen & app shortcuts",
                subtitle = "Pick NFC & contactless payments or Default apps in Lock screen shortcuts",
                iconRes = R.drawable.ic_lock_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                shape = middleGroupShape(),
                cardBackground = cardBackground
            )

            StaticInfoRow(
                title = "Pixel Quick Tap",
                subtitle = "Settings → System → Gestures → Quick Tap → Open Tap to Pay",
                iconRes = R.drawable.ic_touch_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                shape = bottomGroupShape(),
                cardBackground = cardBackground
            )
        }
    }
}

@Composable
private fun WalletAppRow(
    app: DiscoveredWalletApp,
    subtitle: String,
    shape: Shape,
    cardBackground: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        shape = shape,
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppIconOrFallback(packageName = app.packageName)

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            if (app.isDefault) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.testTag("badge_default_${app.packageName}")
                ) {
                    Text(
                        text = "Default",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))
            }

            Icon(
                painter = painterResource(R.drawable.ic_open_in_new),
                contentDescription = "Open ${app.label}",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ManageWalletAppToggleRow(
    app: DiscoveredWalletApp,
    subtitle: String,
    shape: Shape,
    cardBackground: Color,
    onToggle: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Switch) { onToggle(!app.isVisible) }
            .testTag("manage_row_${app.packageName}"),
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
            AppIconOrFallback(packageName = app.packageName)

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Switch(
                checked = app.isVisible,
                onCheckedChange = onToggle,
                modifier = Modifier.testTag("switch_${app.packageName}")
            )
        }
    }
}

@Composable
internal fun AppIconOrFallback(packageName: String) {
    val context = LocalContext.current
    val bitmap = remember(packageName) {
        runCatching {
            WalletDiscoveryRepository.loadAppIcon(context, packageName)
                ?.toBitmap(width = 96, height = 96)
                ?.asImageBitmap()
        }.getOrNull()
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        IconBadge(
            iconRes = R.drawable.ic_wallet_monochrome,
            containerColor = MaterialTheme.colorScheme.primaryFixed,
            contentColor = MaterialTheme.colorScheme.onPrimaryFixed
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FloatingWalletDock(
    activeTab: WalletTab,
    onSelectTab: (WalletTab) -> Unit,
    onQuickSwitch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryFixed,
            shadowElevation = 6.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                WalletTab.entries.forEach { tab ->
                    val isSelected = tab == activeTab
                    val pillBg by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryFixed
                        } else {
                            Color.Transparent
                        },
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "tab_pill_bg"
                    )
                    val contentTint by animateColorAsState(
                        targetValue = if (isSelected) {
                            MaterialTheme.colorScheme.primaryFixed
                        } else {
                            MaterialTheme.colorScheme.onPrimaryFixed
                        },
                        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                        label = "tab_pill_tint"
                    )
                    val horizontalPad by animateDpAsState(
                        targetValue = if (isSelected) 16.dp else 14.dp,
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                        label = "tab_pill_pad"
                    )

                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(pillBg)
                            .semantics { selected = isSelected }
                            .clickable(role = Role.Tab) { onSelectTab(tab) }
                            .padding(horizontal = horizontalPad)
                            .testTag(tab.tag),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            painter = painterResource(tab.iconRes),
                            contentDescription = tab.label,
                            tint = contentTint,
                            modifier = Modifier.size(20.dp)
                        )
                        AnimatedVisibility(
                            visible = isSelected,
                            enter = expandHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) +
                                fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                            exit = shrinkHorizontally(MaterialTheme.motionScheme.fastSpatialSpec()) +
                                fadeOut(MaterialTheme.motionScheme.fastEffectsSpec())
                        ) {
                            Row {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = contentTint
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = onQuickSwitch)
                .testTag("fab_quick_switch"),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.primaryFixedDim,
            contentColor = MaterialTheme.colorScheme.onPrimaryFixed,
            shadowElevation = 6.dp
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_nfc_monochrome),
                    contentDescription = "Switch default wallet",
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
internal fun SectionHeader(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, bottom = 6.dp)
    )
}

@Composable
internal fun GroupedActionRow(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeContainer: Color,
    badgeContent: Color,
    @DrawableRes trailingIconRes: Int,
    shape: Shape,
    cardBackground: Color,
    tag: String,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
        shape = shape,
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                iconRes = iconRes,
                containerColor = badgeContainer,
                contentColor = badgeContent
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Icon(
                painter = painterResource(trailingIconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun GroupedToggleRow(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeContainer: Color,
    badgeContent: Color,
    checked: Boolean,
    shape: Shape,
    cardBackground: Color,
    rowTag: String,
    switchTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .testTag(rowTag),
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
            IconBadge(
                iconRes = iconRes,
                containerColor = badgeContainer,
                contentColor = badgeContent
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.testTag(switchTag)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DestinationRow(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeContainer: Color,
    badgeContent: Color,
    selected: Boolean,
    shape: Shape,
    cardBackground: Color,
    tag: String,
    onClick: () -> Unit
) {
    val rowBg by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            cardBackground
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "dest_row_bg"
    )
    val rowContent by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "dest_row_content"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag(tag),
        shape = shape,
        color = rowBg,
        contentColor = rowContent
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                iconRes = iconRes,
                containerColor = badgeContainer,
                contentColor = badgeContent
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = rowContent.copy(alpha = 0.76f)
                )
            }

            if (selected) {
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_check),
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StaticInfoRow(
    title: String,
    subtitle: String,
    @DrawableRes iconRes: Int,
    badgeContainer: Color,
    badgeContent: Color,
    shape: Shape,
    cardBackground: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                iconRes = iconRes,
                containerColor = badgeContainer,
                contentColor = badgeContent
            )

            Spacer(modifier = Modifier.width(16.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun IconBadge(
    @DrawableRes iconRes: Int,
    containerColor: Color,
    contentColor: Color
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(containerColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(20.dp)
        )
    }
}

internal fun groupItemShape(index: Int, totalCount: Int): Shape = when {
    totalCount <= 1 -> singleGroupShape()
    index == 0 -> topGroupShape()
    index == totalCount - 1 -> bottomGroupShape()
    else -> middleGroupShape()
}

internal fun topGroupShape(): Shape = RoundedCornerShape(
    topStart = 24.dp,
    topEnd = 24.dp,
    bottomStart = 6.dp,
    bottomEnd = 6.dp
)

internal fun middleGroupShape(): Shape = RoundedCornerShape(6.dp)

internal fun bottomGroupShape(): Shape = RoundedCornerShape(
    topStart = 6.dp,
    topEnd = 6.dp,
    bottomStart = 24.dp,
    bottomEnd = 24.dp
)

internal fun singleGroupShape(): Shape = RoundedCornerShape(24.dp)

@Composable
internal fun TopEdgeFadeScrim(
    pageBackground: Color,
    modifier: Modifier = Modifier
) {
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarHeight + 40.dp)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to pageBackground,
                        0.50f to pageBackground.copy(alpha = 0.88f),
                        1.0f to Color.Transparent
                    )
                )
            )
    )
}

@Composable
internal fun BottomEdgeFadeScrim(
    pageBackground: Color,
    modifier: Modifier = Modifier
) {
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(navBarHeight + 36.dp)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.55f to pageBackground.copy(alpha = 0.88f),
                        1.0f to pageBackground
                    )
                )
            )
    )
}
