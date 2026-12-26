package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.WatchMode
import com.example.ui.components.formatPairingCodeDisplay
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun TvLanPairingInfoCard(
    guardState: GuardState,
    onOpenQrDialog: () -> Unit
) {
    AnimatedVisibility(visible = guardState.tvServerEnabled) {
        val semantic = LocalKidShieldColors.current
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(semantic.familyContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (guardState.isTvDevice) Icons.Default.Tv else Icons.Default.CastConnected,
                            contentDescription = "Điều khiển từ điện thoại",
                            tint = semantic.family
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ghép nối với Điện thoại cùng Wi-Fi",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Mã ghép nối: ${formatPairingCodeDisplay(guardState.pairingCode)}" +
                                if (!guardState.tvLocalIp.isNullOrBlank()) " • IP: ${guardState.tvLocalIp}" else "",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.kidsSafe
                        )
                    }
                }

                FilledTonalButton(
                    onClick = onOpenQrDialog,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("show_qr_pairing_button")
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Hiện mã QR & Mã số ghép nối")
                }
            }
        }
    }
}

@Composable
internal fun SetupAndVpnAlerts(
    guardState: GuardState,
    onRequestSetupPin: () -> Unit,
    onRequestVpnPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onOpenAppBatterySettings: () -> Unit,
    onOpenPhoneRemote: () -> Unit
) {
    val semantic = LocalKidShieldColors.current

    AnimatedVisibility(visible = !guardState.isTvDevice && guardState.deviceRole == DeviceRole.TV_GUARD) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .tvFocusHighlight(shape = MaterialTheme.shapes.medium, focusedBorderColor = semantic.family)
                .clip(MaterialTheme.shapes.medium)
                .clickable(onClick = onOpenPhoneRemote)
                .testTag("phone_role_shortcut_card"),
            shape = MaterialTheme.shapes.medium,
            color = semantic.familyContainer,
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(semantic.family.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PhoneAndroid,
                        contentDescription = "Chế độ Điện thoại điều khiển TV",
                        tint = semantic.family
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bạn muốn điều khiển TV từ Điện thoại?",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                    Text(
                        text = "Chạm để mở màn hình Điều khiển TV (hoặc đổi vai trò máy trong Cài đặt).",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFCBD5E1)
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Mở điều khiển TV",
                    tint = semantic.family
                )
            }
        }
    }

    val requiredSteps = 3
    val doneRequiredSteps = listOf(
        guardState.isPinConfigured,
        guardState.isVpnPermissionGranted,
        guardState.isOverlayPermissionGranted
    ).count { it }
    val needsSetup = guardState.deviceRole == DeviceRole.TV_GUARD && doneRequiredSteps < requiredSteps

    AnimatedVisibility(visible = needsSetup) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Thiết lập nhanh trên TV",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Surface(shape = RoundedCornerShape(50), color = semantic.kidsSafeContainer) {
                        Text(
                            text = "Xong $doneRequiredSteps/$requiredSteps",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = semantic.kidsSafe,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                SetupStepRow(
                    stepNumber = 1,
                    title = "Tạo mã PIN 8 số Phụ huynh",
                    subtitle = "Bảo vệ Chế độ Gia đình & Báo cáo trên TV",
                    isDone = guardState.isPinConfigured,
                    actionLabel = "Tạo PIN",
                    onClick = onRequestSetupPin,
                    testTag = "setup_pin_banner_button"
                )
                SetupStepRow(
                    stepNumber = 2,
                    title = "Bật Lá chắn Ngắt mạng (VPN)",
                    subtitle = "Tự ngắt mạng khi hết giờ & tự mở lại sau khi nghỉ",
                    isDone = guardState.isVpnPermissionGranted,
                    actionLabel = "Bật ngay",
                    onClick = onRequestVpnPermission,
                    testTag = "enable_vpn_button"
                )
                SetupStepRow(
                    stepNumber = 3,
                    title = "Bật Khóa đè lên Game Offline",
                    subtitle = "Đè thông báo khóa lên mọi app/game khi hết giờ hoặc khi tắt TV từ điện thoại",
                    isDone = guardState.isOverlayPermissionGranted,
                    actionLabel = "Cấp quyền",
                    onClick = onRequestOverlayPermission,
                    testTag = "enable_overlay_button"
                )
                SetupStepRow(
                    stepNumber = 4,
                    title = "(Tùy chọn) Quyền Tắt màn hình TV",
                    subtitle = "Xiaomi Google TV thường ẩn mục này; nếu không bật được vẫn đè thông báo khóa & ngắt mạng bình thường",
                    isDone = guardState.isDeviceAdminActive,
                    actionLabel = "Thử bật",
                    onClick = onRequestDeviceAdmin,
                    testTag = "enable_device_admin_button"
                )

                OutlinedButton(
                    onClick = onOpenAppBatterySettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("setup_battery_unrestricted_button")
                ) {
                    Text("Mở Cài đặt App (Tắt Tiết kiệm pin để chạy nền ổn định)")
                }
            }
        }
    }
}

@Composable
private fun SetupStepRow(
    stepNumber: Int,
    title: String,
    subtitle: String,
    isDone: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
    testTag: String
) {
    val semantic = LocalKidShieldColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (isDone) semantic.kidsSafeContainer.copy(alpha = 0.35f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = if (isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = if (isDone) "Đã hoàn thành" else "Chưa thiết lập",
            tint = if (isDone) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$stepNumber. $title",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = if (isDone) "Đã thiết lập xong" else subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (isDone) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (!isDone) {
            FilledTonalButton(
                onClick = onClick,
                modifier = Modifier
                    .height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag(testTag)
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
internal fun ActionControlsCard(
    guardState: GuardState,
    onRequestFamilyMode: () -> Unit,
    onSwitchToKidsMode: () -> Unit,
    onRequestGrantExtraHour: () -> Unit,
    onTogglePause: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (guardState.activeMode == WatchMode.KIDS) {
            Button(
                onClick = onRequestFamilyMode,
                colors = ButtonDefaults.buttonColors(
                    containerColor = semantic.family,
                    contentColor = Color(0xFF0A0F2C)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(27.dp), focusedBorderColor = Color.White)
                    .testTag("switch_family_button")
            ) {
                Icon(Icons.Default.FamilyRestroom, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.btn_switch_family), style = MaterialTheme.typography.labelLarge)
            }

            if (guardState.isKidsLockedOut) {
                FilledTonalButton(
                    onClick = onRequestGrantExtraHour,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(26.dp))
                        .testTag("grant_extra_hour_button")
                ) {
                    Icon(Icons.Default.AddAlarm, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Mở ngay phiên ${guardState.watchLimitMinutes}p mới (Phụ huynh)")
                }
            } else {
                OutlinedButton(
                    onClick = onTogglePause,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                        .testTag("toggle_pause_button")
                ) {
                    Icon(
                        imageVector = if (guardState.isTimerPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (guardState.isTimerPaused) {
                            "Tiếp tục xem & Mở mạng"
                        } else {
                            "Tạm nghỉ & Ngắt mạng tạm thời"
                        }
                    )
                }
            }
        } else {
            Button(
                onClick = onSwitchToKidsMode,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(27.dp), focusedBorderColor = Color.White)
                    .testTag("switch_kids_button")
            ) {
                Icon(Icons.Default.ChildCare, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.btn_switch_kids), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
