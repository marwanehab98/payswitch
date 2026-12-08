package com.wallet.shortcut.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wallet.shortcut.R
import com.wallet.shortcut.data.RawNotificationRecord
import com.wallet.shortcut.data.RawNotificationStatus
import com.wallet.shortcut.data.TrackableAppOption
import com.wallet.shortcut.data.formatMinorAmount
import com.wallet.shortcut.parser.TestParseResult
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun TrackedAppsSubScreen(
    apps: List<TrackableAppOption>,
    pageBackground: Color,
    cardBackground: Color,
    onBack: () -> Unit,
    onToggleTracked: (String, Boolean) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val filtered = remember(apps, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) {
            apps
        } else {
            apps.filter {
                it.label.lowercase(Locale.ROOT).contains(q) ||
                    it.packageName.lowercase(Locale.ROOT).contains(q)
            }
        }
    }
    val walletApps = remember(filtered) { filtered.filter { it.isDetectedWallet } }
    val otherApps = remember(filtered) { filtered.filterNot { it.isDetectedWallet } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        // LazyListScope builders are not composable: resolve section titles up front.
        val detectedWalletsHeader = stringResource(R.string.detected_wallet_apps)
        val otherAppsHeader = stringResource(R.string.other_installed_apps)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp)
        ) {
            item(key = "top_bar", contentType = "top_bar") {
                SubScreenTopBar(
                    title = stringResource(R.string.tracked_apps),
                    subtitle = stringResource(R.string.tracked_apps_subtitle),
                    cardBackground = cardBackground,
                    backTag = "button_tracked_back",
                    onBack = onBack
                )
            }

            item(key = "search", contentType = "search") {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                    singleLine = true,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .testTag("input_search_tracked_apps")
                )
            }

            trackedAppsSection(
                keyPrefix = "wallet",
                header = detectedWalletsHeader,
                apps = walletApps,
                cardBackground = cardBackground,
                onToggleTracked = onToggleTracked
            )
            trackedAppsSection(
                keyPrefix = "other",
                header = otherAppsHeader,
                apps = otherApps,
                cardBackground = cardBackground,
                onToggleTracked = onToggleTracked
            )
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

private fun LazyListScope.trackedAppsSection(
    keyPrefix: String,
    header: String,
    apps: List<TrackableAppOption>,
    cardBackground: Color,
    onToggleTracked: (String, Boolean) -> Unit
) {
    if (apps.isEmpty()) return
    item(key = "header_$keyPrefix", contentType = "section_header") {
        Box(modifier = Modifier.padding(top = 16.dp)) {
            SectionHeader(header)
        }
    }
    itemsIndexed(
        items = apps,
        key = { _, app -> "$keyPrefix:${app.packageName}" },
        contentType = { _, _ -> "tracked_app_row" }
    ) { index, app ->
        Box(modifier = Modifier.padding(top = if (index == 0) 0.dp else 3.dp)) {
            TrackedAppToggleRow(
                app = app,
                shape = groupItemShape(index, apps.size),
                cardBackground = cardBackground,
                onToggle = { tracked -> onToggleTracked(app.packageName, tracked) }
            )
        }
    }
}

@Composable
internal fun RawNotificationsSubScreen(
    rawNotifications: List<RawNotificationRecord>,
    pageBackground: Color,
    cardBackground: Color,
    onBack: () -> Unit,
    onTestParse: suspend (appLabel: String, title: String, body: String) -> TestParseResult
) {
    var showTestDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBackground)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp)
        ) {
            item(key = "top_bar", contentType = "top_bar") {
                SubScreenTopBar(
                    title = stringResource(R.string.captured_notifications),
                    subtitle = stringResource(R.string.captured_notifications_subtitle),
                    cardBackground = cardBackground,
                    backTag = "button_raw_back",
                    onBack = onBack
                )
            }

            item(key = "test_parser", contentType = "button") {
                FilledTonalButton(
                    onClick = { showTestDialog = true },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .testTag("button_open_test_parser")
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sparkle_monochrome),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.test_parser))
                }
            }

            if (rawNotifications.isEmpty()) {
                item(key = "empty", contentType = "empty") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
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
                            Text(
                                text = stringResource(R.string.no_captured_notifications),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.no_captured_notifications_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                item(key = "header_recent", contentType = "section_header") {
                    Box(modifier = Modifier.padding(top = 16.dp)) {
                        SectionHeader(stringResource(R.string.recent_count, rawNotifications.size))
                    }
                }
                itemsIndexed(
                    items = rawNotifications,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "raw_notification_row" }
                ) { index, item ->
                    Box(modifier = Modifier.padding(top = if (index == 0) 0.dp else 3.dp)) {
                        RawNotificationRow(
                            item = item,
                            shape = groupItemShape(index, rawNotifications.size),
                            cardBackground = cardBackground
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

    if (showTestDialog) {
        TestParserDialog(
            onDismiss = { showTestDialog = false },
            onRunTest = onTestParse
        )
    }
}

@Composable
private fun SubScreenTopBar(
    title: String,
    subtitle: String,
    cardBackground: Color,
    backTag: String,
    onBack: () -> Unit
) {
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
                .testTag(backTag),
            shape = CircleShape,
            color = cardBackground,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.cd_back),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TrackedAppToggleRow(
    app: TrackableAppOption,
    shape: Shape,
    cardBackground: Color,
    onToggle: (Boolean) -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .toggleable(value = app.isTracked, role = Role.Switch, onValueChange = onToggle)
            .testTag("tracked_row_${app.packageName}"),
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
                    text = if (app.isDetectedWallet) stringResource(R.string.detected_nfc_wallet) else app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Switch(
                checked = app.isTracked,
                onCheckedChange = null, // the whole row is the toggle target
                modifier = Modifier.testTag("tracked_switch_${app.packageName}")
            )
        }
    }
}

@Composable
private fun RawNotificationRow(
    item: RawNotificationRecord,
    shape: Shape,
    cardBackground: Color
) {
    val locale = LocalConfiguration.current.locales[0]
    val timeLabel = remember(item.postedAtMs, locale) {
        UiDateFormats.formatter("MMM d · HH:mm", locale)
            .format(Instant.ofEpochMilli(item.postedAtMs).atZone(ZoneId.systemDefault()))
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = cardBackground,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${item.appLabel} · $timeLabel",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = when (item.status) {
                        RawNotificationStatus.PARSED_AI -> MaterialTheme.colorScheme.primaryContainer
                        RawNotificationStatus.PARSED_LOCAL -> MaterialTheme.colorScheme.secondaryContainer
                        RawNotificationStatus.PENDING -> MaterialTheme.colorScheme.tertiaryContainer
                        else -> MaterialTheme.colorScheme.surfaceContainerHighest
                    }
                ) {
                    Text(
                        text = stringResource(item.status.labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            if (item.title.isNotBlank()) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium
                )
            }
            if (item.body.isNotBlank()) {
                Text(
                    text = item.body,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!item.lastError.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.raw_note, item.lastError),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun TestParserDialog(
    onDismiss: () -> Unit,
    onRunTest: suspend (appLabel: String, title: String, body: String) -> TestParseResult
) {
    val scope = rememberCoroutineScope()
    var sampleTitle by remember { mutableStateOf("Purchase approved") }
    var sampleBody by remember {
        mutableStateOf("You spent EGP 245.50 at Carrefour Maadi using card ending in 4821.")
    }
    var isRunning by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<TestParseResult?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.test_parser)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = sampleTitle,
                    onValueChange = { sampleTitle = it },
                    label = { Text(stringResource(R.string.field_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = sampleBody,
                    onValueChange = { sampleBody = it },
                    label = { Text(stringResource(R.string.field_notification_text)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                result?.let { res ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "${stringResource(res.source.labelRes)} · ${res.diagnostic}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val c = res.candidate
                            if (c.isTransaction && c.amountMinor != null) {
                                Text(
                                    text = "${formatMinorAmount(c.amountMinor, c.currency)} · ${c.merchant}",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.test_category, stringResource(c.category.labelRes)) +
                                        c.cardLast4?.let { stringResource(R.string.test_card_suffix, it) }.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.test_not_purchase),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isRunning && (sampleTitle.isNotBlank() || sampleBody.isNotBlank()),
                onClick = {
                    isRunning = true
                    scope.launch {
                        try {
                            result = onRunTest("Sample Bank", sampleTitle, sampleBody)
                        } finally {
                            isRunning = false
                        }
                    }
                }
            ) {
                Text(stringResource(if (isRunning) R.string.parsing else R.string.run_test))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        }
    )
}
