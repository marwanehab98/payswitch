package com.wallet.shortcut.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wallet.shortcut.R
import com.wallet.shortcut.SwitchTarget
import com.wallet.shortcut.data.AiParserStatus

@Composable
internal fun WalletSettingsTab(
    state: WalletUiState,
    actions: WalletScreenActions,
    visibleWalletCount: Int,
    trackedAppCount: Int,
    cardBackground: Color,
    onOpenSubScreen: (SubScreen) -> Unit
) {
    val selectedTarget = state.selectedTarget
    val totalWalletCount = state.walletApps.size
    val rawNotificationCount = state.rawNotifications.size
    val transactionCount = state.transactionCount
    val notificationAccessEnabled = state.notificationAccessEnabled
    val aiStatus = state.aiStatus
    val aiStatusDetail = state.aiStatusDetail
    val aiParserEnabled = state.aiParserEnabled
    val heuristicCount = state.heuristicCount
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Group 1: Destination selector
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader(stringResource(R.string.section_default_destination))

            DestinationRow(
                title = stringResource(R.string.dest_nfc_title),
                subtitle = stringResource(R.string.target_nfc_opens),
                iconRes = R.drawable.ic_nfc_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                selected = selectedTarget == SwitchTarget.NFC_PAYMENTS,
                shape = topGroupShape(),
                cardBackground = cardBackground,
                tag = "option_nfc_payments",
                onClick = { actions.selectTarget(SwitchTarget.NFC_PAYMENTS) }
            )

            DestinationRow(
                title = stringResource(R.string.dest_defaults_title),
                subtitle = stringResource(R.string.target_defaults_opens),
                iconRes = R.drawable.ic_apps_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                selected = selectedTarget == SwitchTarget.DEFAULT_APPS,
                shape = bottomGroupShape(),
                cardBackground = cardBackground,
                tag = "option_default_apps",
                onClick = { actions.selectTarget(SwitchTarget.DEFAULT_APPS) }
            )
        }

        // Group 2: Manage wallet apps visibility sub-page
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader(stringResource(R.string.section_wallet_apps))

            val countSubtitle = when (totalWalletCount) {
                0 -> stringResource(R.string.no_nfc_wallets_detected)
                else -> pluralStringResource(R.plurals.wallets_shown_count, totalWalletCount, visibleWalletCount, totalWalletCount)
            }

            GroupedActionRow(
                title = stringResource(R.string.manage_wallet_apps),
                subtitle = countSubtitle,
                iconRes = R.drawable.ic_wallet_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = singleGroupShape(),
                cardBackground = cardBackground,
                tag = "row_manage_wallet_apps",
                onClick = { onOpenSubScreen(SubScreen.MANAGE_WALLETS) }
            )
        }

        // Group 3: Spending tracker (offline notification capture + on-device Gemini Nano)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader(stringResource(R.string.section_spending_tracker))

            val showDownloadRow = aiParserEnabled && aiStatus == AiParserStatus.DOWNLOADABLE
            val showReparseRow = !showDownloadRow &&
                aiParserEnabled &&
                aiStatus == AiParserStatus.READY &&
                heuristicCount > 0
            val totalTrackerRows = 5 + if (showDownloadRow || showReparseRow) 1 else 0
            var rowIndex = 0

            GroupedActionRow(
                title = stringResource(R.string.notification_access),
                subtitle = if (notificationAccessEnabled) {
                    stringResource(R.string.notification_access_on)
                } else {
                    stringResource(R.string.notification_access_off)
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
                onClick = { actions.openNotificationAccess() }
            )

            GroupedActionRow(
                title = stringResource(R.string.tracked_apps),
                subtitle = when (trackedAppCount) {
                    0 -> stringResource(R.string.tracked_apps_none)
                    else -> pluralStringResource(R.plurals.tracked_apps_count, trackedAppCount, trackedAppCount)
                },
                iconRes = R.drawable.ic_apps_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_tracked_apps",
                onClick = { onOpenSubScreen(SubScreen.TRACKED_APPS) }
            )

            val aiSummary = stringResource(aiStatus.summaryRes)
            val aiSubtitle = if (aiStatus == AiParserStatus.UNAVAILABLE && !aiStatusDetail.isNullOrBlank()) {
                "$aiSummary\n$aiStatusDetail"
            } else {
                aiSummary
            }

            GroupedToggleRow(
                title = stringResource(R.string.ai_title),
                subtitle = aiSubtitle,
                iconRes = R.drawable.ic_sparkle_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                checked = aiParserEnabled,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                rowTag = "row_ai_parser",
                switchTag = "switch_ai_parser",
                onCheckedChange = { actions.toggleAiParser(it) }
            )

            if (showDownloadRow) {
                GroupedActionRow(
                    title = stringResource(R.string.download_gemini),
                    subtitle = stringResource(R.string.download_gemini_subtitle),
                    iconRes = R.drawable.ic_download_monochrome,
                    badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                    badgeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                    trailingIconRes = R.drawable.ic_chevron_right,
                    shape = groupItemShape(rowIndex++, totalTrackerRows),
                    cardBackground = cardBackground,
                    tag = "row_download_ai",
                    onClick = { actions.downloadAiModel() }
                )
            } else if (showReparseRow) {
                GroupedActionRow(
                    title = stringResource(R.string.reparse_all_title),
                    subtitle = pluralStringResource(R.plurals.reparse_all_subtitle, heuristicCount, heuristicCount),
                    iconRes = R.drawable.ic_refresh_monochrome,
                    badgeContainer = MaterialTheme.colorScheme.primaryContainer,
                    badgeContent = MaterialTheme.colorScheme.onPrimaryContainer,
                    trailingIconRes = R.drawable.ic_chevron_right,
                    shape = groupItemShape(rowIndex++, totalTrackerRows),
                    cardBackground = cardBackground,
                    tag = "row_reparse_all_local",
                    onClick = { actions.reparseAllLocal() }
                )
            }

            GroupedActionRow(
                title = stringResource(R.string.captured_and_test),
                subtitle = when (rawNotificationCount) {
                    0 -> stringResource(R.string.captured_none)
                    else -> pluralStringResource(R.plurals.captured_count, rawNotificationCount, rawNotificationCount)
                },
                iconRes = R.drawable.ic_receipt_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                trailingIconRes = R.drawable.ic_chevron_right,
                shape = groupItemShape(rowIndex++, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_raw_notifications",
                onClick = { onOpenSubScreen(SubScreen.RAW_NOTIFICATIONS) }
            )

            GroupedActionRow(
                title = stringResource(R.string.export_csv),
                subtitle = when (transactionCount) {
                    0 -> stringResource(R.string.export_none)
                    else -> pluralStringResource(R.plurals.export_count, transactionCount, transactionCount)
                },
                iconRes = R.drawable.ic_download_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                trailingIconRes = R.drawable.ic_open_in_new,
                shape = groupItemShape(rowIndex, totalTrackerRows),
                cardBackground = cardBackground,
                tag = "row_export_csv",
                onClick = { actions.exportCsv() }
            )
        }

        // Group 4: Setup shortcuts
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            SectionHeader(stringResource(R.string.section_shortcuts))

            StaticInfoRow(
                title = stringResource(R.string.qs_tile),
                subtitle = stringResource(R.string.qs_tile_subtitle),
                iconRes = R.drawable.ic_wallet_monochrome,
                badgeContainer = MaterialTheme.colorScheme.tertiaryFixed,
                badgeContent = MaterialTheme.colorScheme.onTertiaryFixed,
                shape = topGroupShape(),
                cardBackground = cardBackground
            )

            StaticInfoRow(
                title = stringResource(R.string.lock_screen_shortcuts),
                subtitle = stringResource(R.string.lock_screen_shortcuts_subtitle),
                iconRes = R.drawable.ic_lock_monochrome,
                badgeContainer = MaterialTheme.colorScheme.secondaryFixed,
                badgeContent = MaterialTheme.colorScheme.onSecondaryFixed,
                shape = middleGroupShape(),
                cardBackground = cardBackground
            )

            StaticInfoRow(
                title = stringResource(R.string.quick_tap),
                subtitle = stringResource(R.string.quick_tap_subtitle),
                iconRes = R.drawable.ic_touch_monochrome,
                badgeContainer = MaterialTheme.colorScheme.primaryFixed,
                badgeContent = MaterialTheme.colorScheme.onPrimaryFixed,
                shape = bottomGroupShape(),
                cardBackground = cardBackground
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
                        contentDescription = stringResource(R.string.cd_selected),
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
