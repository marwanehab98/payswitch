package com.wallet.shortcut.ui

import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wallet.shortcut.R
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

enum class WalletTab(
    @param:StringRes val labelRes: Int,
    @param:StringRes val headerTitleRes: Int,
    @param:DrawableRes val iconRes: Int,
    val tag: String
) {
    WALLET(R.string.tab_home, R.string.app_name, R.drawable.ic_wallet_monochrome, "tab_wallet"),
    ACTIVITY(R.string.tab_activity, R.string.header_activity, R.drawable.ic_receipt_monochrome, "tab_activity"),
    SETTINGS(R.string.tab_settings, R.string.header_settings, R.drawable.ic_settings_monochrome, "tab_settings")
}

internal enum class SubScreen {
    NONE,
    MANAGE_WALLETS,
    TRACKED_APPS,
    RAW_NOTIFICATIONS
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PreferencesScreen(
    state: WalletUiState,
    actions: WalletScreenActions,
    modifier: Modifier = Modifier
) {
    var activeTab by rememberSaveable { mutableStateOf(WalletTab.WALLET) }
    var activeSubScreen by rememberSaveable { mutableStateOf(SubScreen.NONE) }
    val darkTheme = isSystemInDarkTheme()
    val motionScheme = MaterialTheme.motionScheme
    val uiScope = rememberCoroutineScope()

    val subScreenBackProgress = remember { Animatable(0f) }
    var subScreenSwipeEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    // Read the per-frame progress only in graphicsLayer/draw lambdas; composition only needs to
    // know whether the peek layer is visible at all.
    val isPeekingBehindSubScreen by remember {
        derivedStateOf { subScreenBackProgress.value > 0f }
    }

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

    val walletScrollState = rememberScrollState()
    val settingsScrollState = rememberScrollState()
    val activityListState = rememberLazyListState()
    val layoutDirection = LocalLayoutDirection.current

    // System wallpaper-tinted canvas matching Pixel Settings / Essentials
    val pageBackground = MaterialTheme.colorScheme.surfaceContainer
    val cardBackground = if (darkTheme) {
        MaterialTheme.colorScheme.surfaceContainerHigh
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        // Reveal underlying Settings screen live during predictive back swipe from any sub-screen
        if (activeSubScreen != SubScreen.NONE && isPeekingBehindSubScreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val scale = 0.94f + 0.06f * subScreenBackProgress.value
                        scaleX = scale
                        scaleY = scale
                    }
            ) {
                MainTabbedScreen(
                    activeTab = activeTab,
                    state = state,
                    actions = actions,
                    pageBackground = pageBackground,
                    cardBackground = cardBackground,
                    walletScrollState = walletScrollState,
                    settingsScrollState = settingsScrollState,
                    activityListState = activityListState,
                    onSelectTab = { activeTab = it },
                    onOpenSubScreen = { activeSubScreen = it }
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            drawRect(Color.Black.copy(alpha = 0.22f * (1f - subScreenBackProgress.value)))
                        }
                )
            }
        }

        AnimatedContent(
            targetState = activeSubScreen,
            transitionSpec = {
                val forward = if (layoutDirection == LayoutDirection.Rtl) -1 else 1
                val spatial = motionScheme.fastSpatialSpec<IntOffset>()
                val effects = motionScheme.fastEffectsSpec<Float>()
                // Forward pushes the sub-screen in from the end edge; back reverses it.
                val opening = targetState != SubScreen.NONE
                val enterFrom: (Int) -> Int = { width -> if (opening) forward * width / 3 else -forward * width / 6 }
                val exitTo: (Int) -> Int = { width -> if (opening) -forward * width / 6 else forward * width / 3 }
                val enter = slideInHorizontally(spatial, enterFrom) + fadeIn(effects)
                val exit = slideOutHorizontally(spatial, exitTo) + fadeOut(effects)
                enter togetherWith exit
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
                            walletApps = state.walletApps,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onToggleWalletApp = { pkg, visible -> actions.toggleWalletApp(pkg, visible) }
                        )

                        SubScreen.TRACKED_APPS -> TrackedAppsSubScreen(
                            apps = state.trackableApps,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onToggleTracked = { pkg, tracked -> actions.toggleTrackedApp(pkg, tracked) }
                        )

                        SubScreen.RAW_NOTIFICATIONS -> RawNotificationsSubScreen(
                            rawNotifications = state.rawNotifications,
                            pageBackground = pageBackground,
                            cardBackground = cardBackground,
                            onBack = { activeSubScreen = SubScreen.NONE },
                            onTestParse = { label, title, body -> actions.testParse(label, title, body) }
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
                        state = state,
                        actions = actions,
                        pageBackground = pageBackground,
                        cardBackground = cardBackground,
                        walletScrollState = walletScrollState,
                        settingsScrollState = settingsScrollState,
                        activityListState = activityListState,
                        onSelectTab = { activeTab = it },
                        onOpenSubScreen = { activeSubScreen = it }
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
    state: WalletUiState,
    actions: WalletScreenActions,
    pageBackground: Color,
    cardBackground: Color,
    walletScrollState: ScrollState,
    settingsScrollState: ScrollState,
    activityListState: LazyListState,
    onSelectTab: (WalletTab) -> Unit,
    onOpenSubScreen: (SubScreen) -> Unit
) {
    val walletApps = state.walletApps
    val motionScheme = MaterialTheme.motionScheme
    val defaultWalletApp = remember(walletApps) { walletApps.firstOrNull { it.isDefault } }
    val visibleWalletApps = remember(walletApps) { walletApps.filter { it.isVisible } }
    val trackedAppCount = remember(state.trackableApps) { state.trackableApps.count { it.isTracked } }

    // System bar + display cutout insets are part of the scrolling content so cards slide under the
    // top scrim and never sit beneath a landscape cutout; the bottom leaves room for the floating
    // dock. IME insets are excluded: the sheets that take text input are separate windows.
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout).asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val contentPadding = PaddingValues(
        start = insets.calculateStartPadding(layoutDirection) + 16.dp,
        end = insets.calculateEndPadding(layoutDirection) + 16.dp,
        top = insets.calculateTopPadding() + 28.dp,
        bottom = insets.calculateBottomPadding() + 116.dp
    )
    val header: @Composable (WalletTab) -> Unit = { tab ->
        Text(
            text = stringResource(tab.headerTitleRes),
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
                .semantics { heading() }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = {
                fadeIn(motionScheme.defaultEffectsSpec()) togetherWith
                    fadeOut(motionScheme.fastEffectsSpec())
            },
            label = "tab_content"
        ) { tab ->
            when (tab) {
                WalletTab.WALLET -> TabScrollColumn(walletScrollState, contentPadding) {
                    header(tab)
                    WalletHomeTab(
                        selectedTarget = state.selectedTarget,
                        defaultWalletApp = defaultWalletApp,
                        visibleWalletApps = visibleWalletApps,
                        cardBackground = cardBackground,
                        onOpenNow = { actions.openSelectedTarget() },
                        onOpenWalletApp = { actions.openWalletApp(it) }
                    )
                }

                WalletTab.ACTIVITY -> ActivityTabContent(
                    transactions = state.transactions,
                    selectedMonth = state.selectedMonth,
                    defaultCurrency = state.defaultCurrency,
                    notificationAccessEnabled = state.notificationAccessEnabled,
                    aiStatus = state.aiStatus,
                    syncProgressMessage = state.syncProgressMessage,
                    cardBackground = cardBackground,
                    onSelectMonth = { actions.selectMonth(it) },
                    onOpenNotificationAccess = { actions.openNotificationAccess() },
                    onDownloadAiModel = { actions.downloadAiModel() },
                    onAddManualTransaction = { merchant, amountMinor, currency, category, note ->
                        actions.addManualTransaction(merchant, amountMinor, currency, category, note)
                    },
                    onUpdateTransaction = { actions.updateTransaction(it) },
                    onDeleteTransaction = { actions.deleteTransaction(it) },
                    onReparseTransaction = { actions.reparseTransaction(it) },
                    listState = activityListState,
                    contentPadding = contentPadding,
                    header = { header(tab) }
                )

                WalletTab.SETTINGS -> TabScrollColumn(settingsScrollState, contentPadding) {
                    header(tab)
                    WalletSettingsTab(
                        state = state,
                        actions = actions,
                        visibleWalletCount = visibleWalletApps.size,
                        trackedAppCount = trackedAppCount,
                        cardBackground = cardBackground,
                        onOpenSubScreen = onOpenSubScreen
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
                .drawWithCache {
                    val brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            pageBackground.copy(alpha = 0.88f),
                            pageBackground
                        )
                    )
                    onDrawBehind { drawRect(brush) }
                }
        )

        // Floating Expressive Tab Bar + Quick-Switch Companion Button
        FloatingWalletDock(
            activeTab = activeTab,
            onSelectTab = onSelectTab,
            onQuickSwitch = { actions.openSelectedTarget() },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 20.dp)
        )
    }
}

@Composable
private fun TabScrollColumn(
    scrollState: ScrollState,
    contentPadding: PaddingValues,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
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
                            .height(48.dp)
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
                            contentDescription = stringResource(tab.labelRes),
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
                                    text = stringResource(tab.labelRes),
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
                    contentDescription = stringResource(R.string.cd_switch_default_wallet),
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}
