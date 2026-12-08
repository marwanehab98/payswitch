package com.wallet.shortcut.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wallet.shortcut.DiscoveredWalletApp
import com.wallet.shortcut.R
import com.wallet.shortcut.SwitchTarget

@Composable
internal fun WalletHomeTab(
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
                SectionHeader(stringResource(R.string.section_wallet_apps))

                visibleWalletApps.forEachIndexed { index, app ->
                    val subtitle = when {
                        app.isGoogleWallet -> stringResource(R.string.wallet_kind_google)
                        app.isPaymentCategory -> stringResource(R.string.wallet_kind_payment)
                        else -> stringResource(R.string.wallet_kind_nfc)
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
            SectionHeader(stringResource(R.string.section_default_wallet))

            val switchSubtitle = when (selectedTarget) {
                SwitchTarget.NFC_PAYMENTS -> stringResource(R.string.target_nfc_opens)
                SwitchTarget.DEFAULT_APPS -> stringResource(R.string.target_defaults_opens)
            }

            GroupedActionRow(
                title = stringResource(R.string.switch_default_wallet),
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
                            text = stringResource(R.string.hero_default_wallet, defaultWalletApp.label),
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
                    text = stringResource(R.string.hero_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Spacer(modifier = Modifier.height(4.dp))
            }

            val activeBadgeText = when (selectedTarget) {
                SwitchTarget.NFC_PAYMENTS -> stringResource(R.string.hero_shortcut_nfc)
                SwitchTarget.DEFAULT_APPS -> stringResource(R.string.hero_shortcut_defaults)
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
                        text = stringResource(R.string.badge_default),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))
            }

            Icon(
                painter = painterResource(R.drawable.ic_open_in_new),
                contentDescription = stringResource(R.string.cd_open_app, app.label),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
