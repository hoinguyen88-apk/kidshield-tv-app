package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.ui.components.TimerRingCanvas
import com.example.ui.components.formatMinutesSeconds
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun ModeSelectorSwitchBar(
    guardState: GuardState,
    onSelectKids: () -> Unit,
    onSelectFamily: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val activeMode = guardState.activeMode
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ModeChoiceChip(
                title = "Chế độ Trẻ em",
                subtitle = "${guardState.watchLimitMinutes}p • Nghỉ ${guardState.breakDurationMinutes}p",
                icon = Icons.Default.ChildCare,
                selected = activeMode == WatchMode.KIDS,
                accentColor = semantic.kidsSafe,
                containerColor = semantic.kidsSafeContainer,
                onClick = { if (activeMode != WatchMode.KIDS) onSelectKids() },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mode_selector_kids")
            )
            ModeChoiceChip(
                title = "Chế độ Gia đình",
                subtitle = "PIN 8 số • Tự do",
                icon = Icons.Default.FamilyRestroom,
                selected = activeMode == WatchMode.FAMILY,
                accentColor = semantic.family,
                containerColor = semantic.familyContainer,
                onClick = { if (activeMode != WatchMode.FAMILY) onSelectFamily() },
                modifier = Modifier
                    .weight(1f)
                    .testTag("mode_selector_family")
            )
        }
    }
}

@Composable
private fun ModeChoiceChip(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    accentColor: Color,
    containerColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier = modifier
            .tvFocusHighlight(shape = shape, focusedBorderColor = accentColor)
            .clip(shape)
            .background(if (selected) containerColor else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accentColor else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun HeroModeBannerCard(guardState: GuardState) {
    val semantic = LocalKidShieldColors.current
    val isFamily = guardState.activeMode == WatchMode.FAMILY
    val bannerRes = if (isFamily) R.drawable.img_family_cinema else R.drawable.img_kids_guardian
    val badgeBg = if (isFamily) semantic.familyContainer else semantic.kidsSafeContainer
    val badgeTextColor = if (isFamily) semantic.family else semantic.kidsSafe

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 4.dp
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(id = bannerRes),
                contentDescription = if (isFamily) "Chế độ Gia đình" else "Chế độ Trẻ em",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0xEB080D1A), Color(0xCC080D1A), Color(0x66080D1A))
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = badgeBg.copy(alpha = 0.92f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (isFamily) Icons.Default.FamilyRestroom else Icons.Default.ChildCare,
                                contentDescription = null,
                                tint = badgeTextColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(if (isFamily) R.string.mode_family_badge else R.string.mode_kids_badge),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = badgeTextColor
                            )
                        }
                    }
                    NetworkStatusPill(isBlocked = guardState.isNetworkBlocked)
                }

                Column {
                    Text(
                        text = stringResource(if (isFamily) R.string.mode_family else R.string.mode_kids),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color.White
                    )
                    Text(
                        text = if (isFamily) {
                            stringResource(R.string.family_rule_summary)
                        } else {
                            "Xem ${guardState.watchLimitMinutes}p • Nghỉ ${guardState.breakDurationMinutes}p tự mở lại • Khóa sau 21:00"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )
                }
            }
        }
    }
}

@Composable
private fun NetworkStatusPill(isBlocked: Boolean) {
    val semantic = LocalKidShieldColors.current
    val bg = if (isBlocked) semantic.lockedContainer else semantic.kidsSafeContainer
    val fg = if (isBlocked) semantic.locked else semantic.kidsSafe

    Surface(shape = RoundedCornerShape(50), color = bg.copy(alpha = 0.95f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = if (isBlocked) Icons.Default.WifiOff else Icons.Default.Wifi,
                contentDescription = if (isBlocked) "Đã ngắt mạng" else "Đang kết nối mạng",
                tint = fg,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (isBlocked) "ĐÃ NGẮT MẠNG" else "MẠNG MỞ",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = fg
            )
        }
    }
}

@Composable
internal fun TimerRingCard(guardState: GuardState) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 22.dp, horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val headerTitle = when {
                guardState.activeMode == WatchMode.FAMILY -> stringResource(R.string.family_unlimited_title)
                guardState.isKidsLockedOut &&
                    guardState.lockReason == LockReason.ONE_HOUR_LIMIT &&
                    guardState.breakRemainingSeconds > 0 -> "Thời gian nghỉ chờ tự mở lại mạng"
                else -> stringResource(R.string.kids_timer_title)
            }
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(10.dp))
            TimerRingCanvas(guardState = guardState)
            Spacer(modifier = Modifier.height(8.dp))
            if (guardState.activeMode == WatchMode.KIDS) {
                Text(
                    text = "Giờ hiện tại: ${guardState.currentClockFormatted} • Giới nghiêm: 21:00",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Text(
                    text = "Phiên Gia đình đang chạy: ${formatMinutesSeconds(guardState.activeSessionDurationSeconds)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun LockoutWarningCard(guardState: GuardState) {
    val semantic = LocalKidShieldColors.current
    val isLocked = guardState.activeMode == WatchMode.KIDS && guardState.isKidsLockedOut

    AnimatedVisibility(visible = isLocked) {
        val isCurfew = guardState.lockReason == LockReason.BEDTIME_CURFEW
        val isBreakCooldown = !isCurfew && guardState.breakRemainingSeconds > 0
        val cardBg = if (isBreakCooldown) semantic.warningContainer else semantic.lockedContainer
        val accent = if (isBreakCooldown) semantic.warning else semantic.locked
        val textColor = if (isBreakCooldown) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, accent.copy(alpha = 0.5f), MaterialTheme.shapes.medium),
            shape = MaterialTheme.shapes.medium,
            color = cardBg
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isCurfew -> Icons.Default.NightlightRound
                            isBreakCooldown -> Icons.Default.HourglassBottom
                            else -> Icons.Default.Lock
                        },
                        contentDescription = "Trạng thái khóa TV",
                        tint = accent,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = when {
                            isCurfew -> stringResource(R.string.lock_curfew_title)
                            isBreakCooldown -> "Đã hết ${guardState.watchLimitMinutes} phút xem — Đang nghỉ chờ"
                            else -> stringResource(R.string.lock_1h_title)
                        },
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = textColor
                    )
                }
                Text(
                    text = "Phụ huynh quản lý: ${guardState.parentOwnerName}",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = accent
                )
                Text(
                    text = when {
                        isCurfew -> stringResource(R.string.lock_curfew_subtitle)
                        isBreakCooldown -> "Mạng TV đã ngắt & khóa game offline. TV sẽ tự mở mạng lại cho phiên ${guardState.watchLimitMinutes}p mới sau ${formatMinutesSeconds(guardState.breakRemainingSeconds)}."
                        else -> stringResource(R.string.lock_1h_subtitle)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = textColor.copy(alpha = 0.9f)
                )
                Surface(shape = RoundedCornerShape(50), color = Color.Black.copy(alpha = 0.25f)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AdminPanelSettings,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (guardState.isOverlayPermissionGranted) {
                                "Đã bật khóa đè Game Offline & chống tắt mở lại"
                            } else {
                                stringResource(R.string.anti_reboot_badge)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = textColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CurfewAndShieldCard(guardState: GuardState) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.NightlightRound,
                        contentDescription = stringResource(R.string.curfew_label),
                        tint = semantic.warning
                    )
                }
                Column {
                    Text(
                        text = stringResource(R.string.curfew_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (guardState.secondsUntilCurfew > 0) {
                            val h = guardState.secondsUntilCurfew / 3600
                            val m = (guardState.secondsUntilCurfew % 3600) / 60
                            "Còn ${h}g ${m}p trước giờ khóa 21:00"
                        } else {
                            "Đang trong khung giờ khóa đêm (21:00 – 06:00)"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    text = stringResource(R.string.curfew_value),
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.warning,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
internal fun DashboardVersionFooter(ownerName: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dashboard_version_badge"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "KidShield TV 2.0 • v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = ownerName,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
