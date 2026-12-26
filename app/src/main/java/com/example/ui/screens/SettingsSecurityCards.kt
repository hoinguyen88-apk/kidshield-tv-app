package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun DeviceRoleCard(
    currentRole: DeviceRole,
    isTvHardware: Boolean
) {
    val semantic = LocalKidShieldColors.current
    val isRemote = currentRole == DeviceRole.PARENT_REMOTE || !isTvHardware
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (isRemote) semantic.familyContainer else semantic.kidsSafeContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isRemote) Icons.Default.PhoneAndroid else Icons.Default.Tv,
                    contentDescription = "Vai trò thiết bị",
                    tint = if (isRemote) semantic.family else semantic.kidsSafe
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isRemote) "Điện thoại Điều khiển TV" else "TV Được Bảo Vệ",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (isRemote) {
                        "Tự động nhận diện Điện thoại — chỉ dùng để điều khiển TV, tuyệt đối không khóa hay ngắt mạng máy này."
                    } else {
                        "Tự động nhận diện Android TV / Google TV — áp dụng đếm giờ Trẻ em, ngắt mạng và khóa game khi hết giờ."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun VpnProtectionCard(
    isVpnPermissionGranted: Boolean,
    onRequestVpnPermission: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isVpnPermissionGranted) semantic.kidsSafeContainer else semantic.warningContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.VpnLock,
                        contentDescription = stringResource(R.string.settings_vpn_shield),
                        tint = if (isVpnPermissionGranted) semantic.kidsSafe else semantic.warning
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.settings_vpn_shield),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(
                            if (isVpnPermissionGranted) R.string.settings_vpn_active else R.string.settings_vpn_inactive
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isVpnPermissionGranted) semantic.kidsSafe else semantic.warning
                    )
                }
            }
            if (!isVpnPermissionGranted) {
                Button(
                    onClick = onRequestVpnPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("settings_enable_vpn_button")
                ) {
                    Text(stringResource(R.string.btn_enable_vpn))
                }
            }
        }
    }
}

@Composable
internal fun OverlayBlockerCard(
    isOverlayPermissionGranted: Boolean,
    onRequestOverlayPermission: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isOverlayPermissionGranted) semantic.kidsSafeContainer else semantic.warningContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = "Quyền khóa đè lên Game Offline",
                        tint = if (isOverlayPermissionGranted) semantic.kidsSafe else semantic.warning
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Khóa đè lên Game Offline & Ứng dụng khác",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isOverlayPermissionGranted) {
                            "Đã bật — Khi hết giờ sẽ che toàn màn hình TV, chặn cả game chơi không cần mạng"
                        } else {
                            "Chưa bật — Trẻ vẫn có thể chơi game offline dù mạng đã ngắt nếu chưa cấp quyền này"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isOverlayPermissionGranted) semantic.kidsSafe else semantic.warning
                    )
                }
            }
            if (!isOverlayPermissionGranted) {
                Button(
                    onClick = onRequestOverlayPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("settings_enable_overlay_button")
                ) {
                    Text("Cấp quyền Hiển thị trên ứng dụng khác")
                }
            }
        }
    }
}

@Composable
internal fun DeviceAdminCard(
    guardState: GuardState,
    onRequestDeviceAdmin: () -> Unit,
    onOpenAppBatterySettings: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (guardState.isDeviceAdminActive) semantic.kidsSafeContainer else semantic.familyContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PowerSettingsNew,
                        contentDescription = "Quyền tắt màn hình TV từ xa",
                        tint = if (guardState.isDeviceAdminActive) semantic.kidsSafe else semantic.family
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Tắt màn hình TV & Chạy nền (Device Admin)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (guardState.isDeviceAdminActive) {
                            "Đã kích hoạt — Điện thoại có thể đưa TV vào chế độ ngủ ngay lập tức"
                        } else {
                            "Tùy chọn — Xiaomi Google TV thường ẩn mục này; app sẽ tự đè thông báo khóa, tắt tiếng & ngắt mạng như khi hết giờ xem"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (guardState.isDeviceAdminActive) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (!guardState.isDeviceAdminActive) {
                FilledTonalButton(
                    onClick = onRequestDeviceAdmin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("settings_enable_device_admin_button")
                ) {
                    Text("Thử kích hoạt quyền tắt màn hình TV")
                }
            }
            OutlinedButton(
                onClick = onOpenAppBatterySettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("settings_battery_unrestricted_button")
            ) {
                Text(
                    if (guardState.isIgnoringBatteryOptimizations) {
                        "Đã tắt Tiết kiệm pin (Mở Cài đặt App nếu cần)"
                    } else {
                        "Mở Cài đặt App (Tắt Tiết kiệm pin để giữ khóa chạy nền)"
                    }
                )
            }
        }
    }
}

@Composable
internal fun AntiCleanerCard(
    isIgnoringBatteryOptimizations: Boolean,
    onOpenAppBatterySettings: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_anti_cleaner_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(semantic.kidsSafeContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = "Chống bị Dọn rác TV tắt app",
                        tint = semantic.kidsSafe
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Chống bị \"Dọn rác / Tăng tốc TV\" tắt app",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isIgnoringBatteryOptimizations) {
                            "Đã bật tự hồi sinh nền + Đã miễn tối ưu pin"
                        } else {
                            "Đã bật tự hồi sinh nền (nên tắt thêm Tiết kiệm pin để ổn định nhất)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isIgnoringBatteryOptimizations) semantic.kidsSafe else semantic.warning
                    )
                }
            }
            Text(
                text = "• KidShield TV 2.0 tự động bật lại sau ~1–20 giây nếu trình Dọn RAM đóng ứng dụng nền, và lưu thời gian xem mỗi 5 giây.\n" +
                    "• Lưu ý quan trọng: Nếu trình Dọn rác trên TV \"Buộc dừng\" (force-stop) hẳn app, Android sẽ khóa mọi lệnh tự chạy cho tới khi mở lại app. Hãy vào Quản lý TV / Dọn rác → thêm KidShield TV 2.0 vào Danh sách trắng (Khóa app) để tránh bị tắt.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FilledTonalButton(
                onClick = onOpenAppBatterySettings,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("settings_anti_cleaner_open_app_info")
            ) {
                Text("Mở thông tin App (Tắt tối ưu pin / Kiểm tra tự khởi động)")
            }
        }
    }
}

@Composable
internal fun UninstallProtectionCard(
    guardState: GuardState,
    onToggleUninstallProtection: (Boolean) -> Unit,
    onRequestDeviceAdmin: () -> Unit,
    onRequestPinUninstall: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val isProtected = guardState.uninstallProtectionEnabled
    val isHardwareLocked = isProtected && guardState.isDeviceAdminActive

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_uninstall_protection_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when {
                                isHardwareLocked -> semantic.kidsSafeContainer
                                isProtected -> semantic.warningContainer
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = "Khóa chống gỡ ứng dụng bằng mật khẩu",
                        tint = when {
                            isHardwareLocked -> semantic.kidsSafe
                            isProtected -> semantic.warning
                            else -> MaterialTheme.colorScheme.primary
                        }
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mật khẩu xác nhận khi gỡ ứng dụng trên TV",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when {
                            isHardwareLocked ->
                                "Đang bật trên TV (dùng chung PIN 8 số chuyển chế độ) — Hệ thống chặn nút Gỡ cài đặt và đòi nhập PIN khi muốn gỡ"
                            isProtected ->
                                "Đã bật sẵn khóa bằng PIN 8 số chuyển chế độ trên TV (hãy kích hoạt thêm Quản trị thiết bị bên dưới để Android TV khóa cứng nút Gỡ)"
                            else ->
                                "Chưa bật — Gạt nút bên dưới để dùng chung mã PIN 8 số chuyển chế độ làm mật khẩu chống gỡ app trên TV"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = when {
                            isHardwareLocked -> semantic.kidsSafe
                            isProtected -> semantic.warning
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            if (guardState.lastUnauthorizedDisableAttemptMillis > 0L) {
                val timeLabel = remember(guardState.lastUnauthorizedDisableAttemptMillis) {
                    SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())
                        .format(Date(guardState.lastUnauthorizedDisableAttemptMillis))
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = semantic.warningContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Cảnh báo: Có người vừa thử tắt quyền chống gỡ trên TV trong Cài đặt hệ thống lúc $timeLabel khi chưa nhập PIN.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.warning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            SettingToggleRow(
                icon = Icons.Default.Lock,
                title = "Khóa chống gỡ trên TV bằng PIN 8 số",
                subtitle = if (isProtected) {
                    "Tự dùng chung mã PIN 8 số chuyển chế độ Trẻ em / Gia đình — tắt khóa hoặc gỡ app trên TV đều phải nhập đúng PIN này"
                } else {
                    "Bật để dùng chung mã PIN 8 số chuyển chế độ làm mật khẩu xác nhận khi gỡ KidShield TV 2.0 trên TV"
                },
                checked = isProtected,
                onCheckedChange = onToggleUninstallProtection,
                testTag = "toggle_uninstall_protection"
            )

            if (isProtected && !guardState.isDeviceAdminActive) {
                FilledTonalButton(
                    onClick = onRequestDeviceAdmin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("settings_enable_uninstall_admin_button")
                ) {
                    Text("Kích hoạt Quản trị thiết bị để khóa nút Gỡ Android")
                }
            }

            OutlinedButton(
                onClick = onRequestPinUninstall,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                    .testTag("settings_pin_uninstall_app_button")
            ) {
                Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Gỡ cài đặt ứng dụng (Xác nhận PIN 8 số)")
            }
        }
    }
}
