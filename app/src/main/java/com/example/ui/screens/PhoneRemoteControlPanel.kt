package com.example.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.remote.RemoteTvStatus
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.formatMinutesSeconds
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun PhoneRemoteModeStatusHeader(
    isConnected: Boolean,
    liveStatus: RemoteTvStatus?
) {
    val semantic = LocalKidShieldColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = Icons.Default.Tv,
                contentDescription = null,
                tint = if (isConnected) semantic.kidsSafe else semantic.family
            )
            Column {
                Text(
                    text = if (isConnected) liveStatus!!.deviceName else "Chế độ TV: Gia đình & Trẻ em",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isConnected) {
                        val tvVer = liveStatus!!.tvAppVersion.takeIf { it.isNotBlank() }?.let { " • v$it" }.orEmpty()
                        "${liveStatus.host} • Giờ TV: ${liveStatus.currentClockFormatted}$tvVer"
                    } else {
                        "Ghép nối QR hoặc mã 6 số bên dưới để điều khiển"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(50),
            color = when {
                !isConnected -> semantic.familyContainer
                liveStatus!!.isNetworkBlocked -> semantic.lockedContainer
                else -> semantic.kidsSafeContainer
            }
        ) {
            val pillColor = when {
                !isConnected -> semantic.family
                liveStatus!!.isNetworkBlocked -> semantic.locked
                else -> semantic.kidsSafe
            }
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = when {
                        !isConnected -> Icons.Default.FamilyRestroom
                        liveStatus!!.isNetworkBlocked -> Icons.Default.WifiOff
                        else -> Icons.Default.Wifi
                    },
                    contentDescription = null,
                    tint = pillColor,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = when {
                        !isConnected -> "CHỜ GHÉP NỐI"
                        liveStatus!!.isNetworkBlocked -> "NGẮT MẠNG"
                        else -> "MẠNG MỞ"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = pillColor
                )
            }
        }
    }
}

@Composable
internal fun ConnectedTvStatusBanner(
    connectedStatus: RemoteTvStatus,
    connectedPairToken: String,
    isFamily: Boolean,
    onStartResetPin: () -> Unit,
    onOpenQuickPairForPin: () -> Unit,
    onRemoteUnlockFamilyWithPin: () -> Unit,
    onRemoteGrantHourWithPin: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val isTrustedPair = connectedPairToken.isNotBlank() && !connectedStatus.requirePinForPairedPhone
    Surface(
        shape = RoundedCornerShape(50),
        color = if (isTrustedPair) semantic.kidsSafeContainer.copy(alpha = 0.7f) else semantic.familyContainer
    ) {
        Text(
            text = if (isTrustedPair) {
                "Đã ghép nối tin cậy • Điều khiển 1 chạm không cần nhập lại PIN"
            } else {
                "Yêu cầu nhập PIN 8 số TV khi gửi lệnh từ xa"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (isTrustedPair) semantic.kidsSafe else semantic.family,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }

    val isRemotePoweredOff = connectedStatus.isTvStandbyBlackout
    val isBreakCooldown = !isFamily &&
        connectedStatus.isKidsLockedOut &&
        connectedStatus.lockReason == LockReason.ONE_HOUR_LIMIT &&
        connectedStatus.breakRemainingSeconds > 0

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = when {
            isRemotePoweredOff -> semantic.lockedContainer
            isFamily -> semantic.familyContainer
            isBreakCooldown -> semantic.warningContainer
            else -> semantic.kidsSafeContainer.copy(alpha = 0.7f)
        }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isRemotePoweredOff -> "TV đang tắt & đè thông báo khóa"
                        isFamily -> "TV đang ở Chế độ Gia đình"
                        else -> "TV đang ở Chế độ Trẻ em"
                    },
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                Text(
                    text = when {
                        isRemotePoweredOff -> "Đã ngắt mạng, tắt tiếng và đè màn hình khóa trên TV (chờ Phụ huynh mở lại)"
                        isFamily -> "Mở khóa hoàn toàn cho cả gia đình"
                        connectedStatus.lockReason == LockReason.BEDTIME_CURFEW ->
                            "TV đã khóa giới nghiêm 21:00 (Điện thoại vẫn dùng bình thường)"
                        isBreakCooldown ->
                            "TV đã hết ${connectedStatus.watchLimitMinutes}p xem • Tự mở lại sau ${formatMinutesSeconds(connectedStatus.breakRemainingSeconds)}"
                        connectedStatus.isKidsLockedOut ->
                            "TV đã hết giờ xem & ngắt mạng (Điện thoại vẫn bình thường)"
                        else -> "Xem ${connectedStatus.watchLimitMinutes}p • Nghỉ ${connectedStatus.breakDurationMinutes}p tự mở lại"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFE2E8F0)
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                if (isRemotePoweredOff) {
                    Text(text = "Đã tắt", style = MaterialTheme.typography.labelSmall, color = semantic.locked)
                } else if (isBreakCooldown) {
                    Text(text = "Chờ mở lại", style = MaterialTheme.typography.labelSmall, color = semantic.warning)
                }
                Text(
                    text = when {
                        isRemotePoweredOff -> "KHÓA"
                        isFamily -> "∞"
                        isBreakCooldown -> formatMinutesSeconds(connectedStatus.breakRemainingSeconds)
                        else -> formatMinutesSeconds(connectedStatus.effectiveRemainingSeconds)
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    color = if (isRemotePoweredOff) semantic.locked else Color.White
                )
            }
        }
    }

    if (connectedStatus.isKidsLockedOut || isRemotePoweredOff) {
        RemoteLockoutPinCard(
            connectedStatus = connectedStatus,
            hasPairToken = connectedPairToken.isNotBlank(),
            onStartResetPin = onStartResetPin,
            onOpenQuickPairForPin = onOpenQuickPairForPin,
            onRemoteUnlockFamilyWithPin = onRemoteUnlockFamilyWithPin,
            onRemoteGrantHourWithPin = onRemoteGrantHourWithPin
        )
    }
}

@Composable
private fun RemoteLockoutPinCard(
    connectedStatus: RemoteTvStatus,
    hasPairToken: Boolean,
    onStartResetPin: () -> Unit,
    onOpenQuickPairForPin: () -> Unit,
    onRemoteUnlockFamilyWithPin: () -> Unit,
    onRemoteGrantHourWithPin: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val isCurfewLock = connectedStatus.lockReason == LockReason.BEDTIME_CURFEW
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, semantic.warning.copy(alpha = 0.7f), MaterialTheme.shapes.medium)
            .testTag("remote_lockout_pin_unlock_card"),
        shape = MaterialTheme.shapes.medium,
        color = semantic.warningContainer.copy(alpha = 0.45f)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Pin, contentDescription = null, tint = semantic.warning, modifier = Modifier.size(20.dp))
                Text(
                    text = "TV đang khóa màn hình — Nhập PIN 8 số trên Điện thoại",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
            }
            Text(
                text = when {
                    !connectedStatus.isPinConfigured ->
                        "TV chưa thiết lập mã PIN 8 số. Hãy tạo PIN ngay từ điện thoại để mở khóa & quản lý TV:"
                    isCurfewLock ->
                        "Đang trong khung giờ ngủ 21:00–06:00. Không cần dùng Remote TV — nhập PIN trên điện thoại để mở Chế độ Gia đình:"
                    else ->
                        "Không cần dùng Remote TV — nhập mã PIN 8 số ngay trên điện thoại để mở TV & xem tiếp:"
                },
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE2E8F0)
            )
            if (!connectedStatus.isPinConfigured) {
                Button(
                    onClick = { if (hasPairToken) onStartResetPin() else onOpenQuickPairForPin() },
                    colors = ButtonDefaults.buttonColors(containerColor = semantic.warning, contentColor = Color(0xFF0A0F2C)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("remote_lockout_setup_pin_button")
                ) {
                    Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (hasPairToken) "Tạo mã PIN 8 số ngay" else "Ghép QR / 6 số để tạo PIN", maxLines = 1)
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onRemoteUnlockFamilyWithPin,
                        colors = ButtonDefaults.buttonColors(containerColor = semantic.family, contentColor = Color(0xFF0A0F2C)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                            .testTag("remote_pin_unlock_family_button")
                    ) {
                        Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("PIN → Mở Gia đình", maxLines = 1)
                    }
                    if (!isCurfewLock) {
                        FilledTonalButton(
                            onClick = onRemoteGrantHourWithPin,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                                .testTag("remote_pin_grant_hour_button")
                        ) {
                            Icon(Icons.Default.AddAlarm, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("PIN → Thêm ${connectedStatus.watchLimitMinutes}p", maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun UnpairedPreviewBanner(guardState: GuardState, isConnecting: Boolean) {
    val semantic = LocalKidShieldColors.current
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = semantic.familyContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (isConnecting) "Đang tự kết nối tới Xiaomi TV trên Wi-Fi nhà..." else "Chế độ Gia đình • Không giới hạn (∞)",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                Text(
                    text = if (isConnecting) {
                        "Sau khi kết nối xong, bạn có thể nhập PIN 8 số mở khóa TV ngay tại đây"
                    } else {
                        "Cả nhà cùng xem tự do • Trẻ em: ${guardState.watchLimitMinutes}p/phiên, khóa 21:00"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFE2E8F0)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (isConnecting) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp, color = semantic.family)
            } else {
                Text(text = "∞", style = MaterialTheme.typography.headlineSmall, color = semantic.family)
            }
        }
    }
}

@Composable
internal fun RemoteModeSwitchButtonsRow(
    isConnected: Boolean,
    isFamily: Boolean,
    liveStatus: RemoteTvStatus?,
    guardState: GuardState,
    onRemoteSwitchKids: () -> Unit,
    onRemoteSwitchFamily: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val limitMinutes = liveStatus?.watchLimitMinutes ?: guardState.watchLimitMinutes
    val kidsActive = isConnected && !isFamily &&
        (liveStatus?.isKidsLockedOut != true) &&
        (liveStatus?.isTvStandbyBlackout != true)
    val familyActive = isConnected && isFamily
    val glowTransition = rememberInfiniteTransition(label = "activeModeGlow")
    val glowAlpha by glowTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(animation = tween(durationMillis = 1000), repeatMode = RepeatMode.Reverse),
        label = "glowPulse"
    )
    val kidsShape = RoundedCornerShape(24.dp)
    val familyShape = RoundedCornerShape(24.dp)
    val familyRingColor = Color(0xFFFDE047)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier.weight(1f).then(
                if (kidsActive) {
                    Modifier.drawBehind {
                        drawRoundRect(
                            color = semantic.kidsSafe.copy(alpha = 0.38f * glowAlpha),
                            cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                            style = Stroke(width = 8.dp.toPx())
                        )
                    }.border(2.5.dp, semantic.kidsSafe.copy(alpha = 0.75f + 0.25f * glowAlpha), kidsShape)
                } else Modifier
            )
        ) {
            Button(
                onClick = onRemoteSwitchKids,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                border = if (!kidsActive && isConnected) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)) else null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        kidsActive -> semantic.kidsSafe
                        !isConnected -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    },
                    contentColor = when {
                        kidsActive -> Color(0xFF042F1E)
                        !isConnected -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    .tvFocusHighlight(shape = kidsShape)
                    .testTag("remote_switch_kids_button")
            ) {
                Icon(if (kidsActive) Icons.Default.CheckCircle else Icons.Default.ChildCare, null, Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = if (kidsActive) "Đang Trẻ em (${limitMinutes}p)" else "Bật Trẻ em (${limitMinutes}p)",
                    maxLines = 1,
                    fontWeight = if (kidsActive) FontWeight.Bold else FontWeight.Medium
                )
            }
        }
        Box(
            modifier = Modifier.weight(1f).then(
                if (familyActive) {
                    Modifier.drawBehind {
                        drawRoundRect(
                            color = familyRingColor.copy(alpha = 0.42f * glowAlpha),
                            cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                            style = Stroke(width = 8.dp.toPx())
                        )
                    }.border(2.5.dp, familyRingColor.copy(alpha = 0.78f + 0.22f * glowAlpha), familyShape)
                } else Modifier
            )
        ) {
            Button(
                onClick = onRemoteSwitchFamily,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                border = if (!familyActive && isConnected) BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)) else null,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (familyActive || !isConnected) semantic.family else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (familyActive || !isConnected) Color(0xFF0A0F2C) else MaterialTheme.colorScheme.onSurfaceVariant
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    .tvFocusHighlight(shape = familyShape)
                    .testTag("remote_switch_family_button")
            ) {
                Icon(if (familyActive) Icons.Default.CheckCircle else Icons.Default.FamilyRestroom, null, Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Chế độ Gia đình", maxLines = 1, fontWeight = if (familyActive) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
}

@Composable
internal fun RemoteQuickActionsRow(
    isConnected: Boolean,
    isStandbyBlackout: Boolean,
    remoteState: PhoneRemoteUiState,
    onRemoteGrantHour: () -> Unit,
    onRemoteFetchReport: () -> Unit,
    onRemotePowerOffTv: () -> Unit,
    onRemoteWakeTv: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    if (isConnected) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                onClick = onRemoteGrantHour,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("remote_grant_hour_button")
            ) {
                Icon(Icons.Default.AddAlarm, null, Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Cấp thêm 1h", maxLines = 1)
            }
            FilledTonalButton(
                onClick = onRemoteFetchReport,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("remote_fetch_report_button")
            ) {
                Icon(Icons.Default.BarChart, null, Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Báo cáo TV", maxLines = 1)
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onRemotePowerOffTv,
                enabled = !remoteState.isConnecting,
                colors = ButtonDefaults.buttonColors(containerColor = semantic.locked, contentColor = Color.White),
                modifier = Modifier.weight(1f).height(50.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp), focusedBorderColor = Color.White)
                    .testTag("remote_power_off_button")
            ) {
                Icon(Icons.Default.PowerSettingsNew, null, Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Tắt TV ngay (1 chạm)")
            }
            if (isStandbyBlackout) {
                FilledTonalButton(
                    onClick = onRemoteWakeTv,
                    modifier = Modifier.weight(1f).height(50.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                        .testTag("remote_wake_tv_button")
                ) {
                    Icon(Icons.Default.WbSunny, null, Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Mở lại TV")
                }
            }
        }
    } else {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onRemoteGrantHour,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("remote_grant_hour_button")
            ) {
                Icon(Icons.Default.AddAlarm, null, Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Thêm 1h", maxLines = 1)
            }
            FilledTonalButton(
                onClick = onRemoteFetchReport,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("remote_fetch_report_button")
            ) {
                Icon(Icons.Default.BarChart, null, Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Báo cáo", maxLines = 1)
            }
            Button(
                onClick = onRemotePowerOffTv,
                enabled = !remoteState.isConnecting,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = semantic.locked, contentColor = Color.White),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp), focusedBorderColor = Color.White)
                    .testTag("remote_power_off_button")
            ) {
                Icon(Icons.Default.PowerSettingsNew, null, Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Tắt TV", maxLines = 1)
            }
        }
    }
}
