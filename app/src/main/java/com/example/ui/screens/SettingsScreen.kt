package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.WatchMode
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(
    guardState: GuardState,
    onUnlockParent: () -> Unit,
    onRequestVpnPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onSelectDeviceRole: (DeviceRole) -> Unit,
    onUpdateWatchAndBreakMinutes: (Int, Int) -> Unit,
    onToggleAutoSleepOnLockout: (Boolean) -> Unit,
    onToggleRequirePinForPairedPhone: (Boolean) -> Unit,
    onToggleShuffledKeypad: (Boolean) -> Unit,
    onToggleLockToKidsOnBoot: (Boolean) -> Unit,
    onToggleTvServer: (Boolean) -> Unit,
    onGrantNewKidsHour: () -> Unit,
    onChangePin: () -> Unit,
    onLockParentPanel: () -> Unit,
    onRequestDeviceAdmin: () -> Unit = {},
    onOpenAppBatterySettings: () -> Unit = {},
    onUpdateParentOwnerName: (String) -> Unit = {},
    onToggleUninstallProtection: (Boolean) -> Unit = {},
    onRequestPinUninstall: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isParentRemote = guardState.deviceRole == DeviceRole.PARENT_REMOTE
    val isUnlocked = isParentRemote ||
        guardState.isParentUnlockedInApp ||
        guardState.activeMode == WatchMode.FAMILY

    if (!isUnlocked) {
        ParentLockedGate(
            title = "Cài đặt dành cho Phụ huynh",
            description = "Nhập mã PIN 8 số để thay đổi cấu hình bảo mật, chu kỳ xem/nghỉ, cấp thêm giờ hoặc đổi mã PIN.",
            onUnlock = onUnlockParent,
            modifier = modifier
        )
        return
    }

    val semantic = LocalKidShieldColors.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Device Role Card (Phones are always Parent Remote; TVs are always Protected TV)
        DeviceRoleCard(
            currentRole = guardState.deviceRole,
            isTvHardware = guardState.isTvDevice
        )

        if (isParentRemote) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = semantic.kidsSafeContainer.copy(alpha = 0.45f),
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Điện thoại chỉ dùng để điều khiển TV",
                        style = MaterialTheme.typography.titleMedium,
                        color = semantic.kidsSafe
                    )
                    Text(
                        text = "• Máy này không bao giờ bật VPN, không đếm giờ và không tự khóa khi TV hết giờ xem.\n" +
                            "• Toàn bộ lệnh Bật Trẻ em, Gia đình, Cấp thêm giờ, Tắt TV được thực hiện ở tab Điều khiển TV.\n" +
                            "• Khóa mật khẩu chống gỡ chỉ áp dụng trên TV (cài đặt trong Cài đặt trên TV); bạn có thể gỡ ứng dụng trên điện thoại bình thường bất cứ lúc nào.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            AppVersionInfoCard(ownerName = guardState.parentOwnerName)
            return@Column
        }

        // VPN Protection Card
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
                            .background(
                                if (guardState.isVpnPermissionGranted) semantic.kidsSafeContainer
                                else semantic.warningContainer
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.VpnLock,
                            contentDescription = stringResource(R.string.settings_vpn_shield),
                            tint = if (guardState.isVpnPermissionGranted) semantic.kidsSafe else semantic.warning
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
                                if (guardState.isVpnPermissionGranted) R.string.settings_vpn_active
                                else R.string.settings_vpn_inactive
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (guardState.isVpnPermissionGranted) semantic.kidsSafe else semantic.warning
                        )
                    }
                }
                if (!guardState.isVpnPermissionGranted) {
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

        // Overlay Game Blocker Card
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
                            .background(
                                if (guardState.isOverlayPermissionGranted) semantic.kidsSafeContainer
                                else semantic.warningContainer
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = "Quyền khóa đè lên Game Offline",
                            tint = if (guardState.isOverlayPermissionGranted) semantic.kidsSafe else semantic.warning
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Khóa đè lên Game Offline & Ứng dụng khác",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (guardState.isOverlayPermissionGranted) {
                                "Đã bật — Khi hết giờ sẽ che toàn màn hình TV, chặn cả game chơi không cần mạng"
                            } else {
                                "Chưa bật — Trẻ vẫn có thể chơi game offline dù mạng đã ngắt nếu chưa cấp quyền này"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (guardState.isOverlayPermissionGranted) semantic.kidsSafe else semantic.warning
                        )
                    }
                }
                if (!guardState.isOverlayPermissionGranted) {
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

        // Device Admin Power-Off Card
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
                            .background(
                                if (guardState.isDeviceAdminActive) semantic.kidsSafeContainer
                                else semantic.familyContainer
                            ),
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

        // Anti-Junk-Cleaner Self-Healing Card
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
                            text = if (guardState.isIgnoringBatteryOptimizations) {
                                "Đã bật tự hồi sinh nền + Đã miễn tối ưu pin"
                            } else {
                                "Đã bật tự hồi sinh nền (nên tắt thêm Tiết kiệm pin để ổn định nhất)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (guardState.isIgnoringBatteryOptimizations) semantic.kidsSafe else semantic.warning
                        )
                    }
                }
                Text(
                    text = "• KidShield TV tự động bật lại sau ~1–20 giây nếu trình Dọn RAM đóng ứng dụng nền, và lưu thời gian xem mỗi 5 giây.\n" +
                        "• Lưu ý quan trọng: Nếu trình Dọn rác trên TV \"Buộc dừng\" (force-stop) hẳn app, Android sẽ khóa mọi lệnh tự chạy cho tới khi mở lại app. Hãy vào Quản lý TV / Dọn rác → thêm KidShield TV vào Danh sách trắng (Khóa app) để tránh bị tắt.",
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

        // Watch & Break Cycle Selector
        Surface(
            modifier = Modifier.fillMaxWidth(),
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Timer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Chu kỳ Xem & Nghỉ tự mở lại mạng",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Xem ${guardState.watchLimitMinutes}p → Ngắt mạng & khóa game ${guardState.breakDurationMinutes}p → Tự mở lại",
                            style = MaterialTheme.typography.bodySmall,
                            color = semantic.kidsSafe
                        )
                    }
                }

                Text(
                    text = "Thời lượng xem mỗi phiên:",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(30, 60, 90).forEach { mins ->
                        DurationChoiceChip(
                            label = "$mins phút",
                            selected = guardState.watchLimitMinutes == mins,
                            onClick = { onUpdateWatchAndBreakMinutes(mins, guardState.breakDurationMinutes) },
                            testTag = "watch_minutes_$mins",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Text(
                    text = "Thời gian nghỉ trước khi tự mở lại:",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(15, 30, 60).forEach { mins ->
                        DurationChoiceChip(
                            label = "$mins phút",
                            selected = guardState.breakDurationMinutes == mins,
                            onClick = { onUpdateWatchAndBreakMinutes(guardState.watchLimitMinutes, mins) },
                            testTag = "break_minutes_$mins",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Security Toggles
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SettingToggleRow(
                    icon = Icons.Default.CastConnected,
                    title = "Cho phép Điện thoại điều khiển TV qua Wi-Fi",
                    subtitle = if (guardState.tvServerEnabled && !guardState.tvLocalIp.isNullOrBlank()) {
                        "Đang mở tại ${guardState.tvLocalIp}:${guardState.tvServerPort} (hoạt động cả khi TV ngắt mạng)"
                    } else {
                        "Bật trên Xiaomi Google TV để đổi chế độ & xem báo cáo từ điện thoại cùng Wi-Fi"
                    },
                    checked = guardState.tvServerEnabled,
                    onCheckedChange = onToggleTvServer,
                    testTag = "toggle_tv_server"
                )

                SettingToggleRow(
                    icon = Icons.Default.Pin,
                    title = "Yêu cầu PIN 8 số với Điện thoại đã ghép nối",
                    subtitle = if (guardState.requirePinForPairedPhone) {
                        "Đang bật — Mỗi lần bấm đổi chế độ trên điện thoại phải nhập lại PIN 8 số"
                    } else {
                        "Đang tắt (Khuyên dùng) — Điện thoại đã ghép nối QR/6 số bấm đổi chế độ 1 chạm"
                    },
                    checked = guardState.requirePinForPairedPhone,
                    onCheckedChange = onToggleRequirePinForPairedPhone,
                    testTag = "toggle_require_pin_paired"
                )

                SettingToggleRow(
                    icon = Icons.Default.Bedtime,
                    title = "Tự đưa TV vào chế độ ngủ khi hết giờ",
                    subtitle = "Khi hết giờ sẽ ngắt tiếng và tắt màn hình ngay nếu đã bật Device Admin",
                    checked = guardState.autoSleepOnLockout,
                    onCheckedChange = onToggleAutoSleepOnLockout,
                    testTag = "toggle_auto_sleep_lockout"
                )

                SettingToggleRow(
                    icon = Icons.Default.Shuffle,
                    title = stringResource(R.string.settings_anti_peek),
                    subtitle = stringResource(R.string.settings_anti_peek_desc),
                    checked = guardState.shuffledKeypadEnabled,
                    onCheckedChange = onToggleShuffledKeypad,
                    testTag = "toggle_shuffled_keypad"
                )

                SettingToggleRow(
                    icon = Icons.Default.RestartAlt,
                    title = stringResource(R.string.settings_boot_kids),
                    subtitle = stringResource(R.string.settings_boot_kids_desc),
                    checked = guardState.lockToKidsOnBoot,
                    onCheckedChange = onToggleLockToKidsOnBoot,
                    testTag = "toggle_boot_kids"
                )
            }
        }

        // Policy Overview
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
                Text(
                    text = "Quy tắc bảo vệ đang áp dụng",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                PolicyRow(
                    icon = Icons.Default.ChildCare,
                    text = "Chế độ Trẻ em: xem tối đa ${guardState.watchLimitMinutes} phút, tự ngắt mạng & khóa game trong ${guardState.breakDurationMinutes} phút rồi tự mở lại."
                )
                PolicyRow(
                    icon = Icons.Default.NightlightRound,
                    text = "Khung giờ giới nghiêm: khóa hoàn toàn Chế độ Trẻ em từ 21:00 đến 06:00."
                )
                PolicyRow(
                    icon = Icons.Default.EnhancedEncryption,
                    text = "Mã PIN 8 số băm PBKDF2-SHA256, che giấu tức thì khi nhập và chống tắt mở lại."
                )
            }
        }

        // Parent Owner Name Card
        var ownerInput by remember(guardState.parentOwnerName) { mutableStateOf(guardState.parentOwnerName) }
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "Tên Phụ huynh hiển thị khi hết giờ xem",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Hiện trên màn hình khóa TV khi hết số giờ xem",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OutlinedTextField(
                    value = ownerInput,
                    onValueChange = { ownerInput = it },
                    label = { Text("Tên Phụ huynh") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_parent_owner_input")
                )
                FilledTonalButton(
                    onClick = { onUpdateParentOwnerName(ownerInput) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("settings_save_owner_button")
                ) {
                    Text("Lưu tên Phụ huynh")
                }
            }
        }

        // Parent Actions
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                onClick = onGrantNewKidsHour,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(26.dp))
                    .testTag("settings_grant_hour_button")
            ) {
                Icon(Icons.Default.AddAlarm, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Mở ngay phiên ${guardState.watchLimitMinutes} phút mới cho Trẻ em")
            }

            OutlinedButton(
                onClick = onChangePin,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(26.dp))
                    .testTag("settings_change_pin_button")
            ) {
                Icon(Icons.Default.Pin, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.settings_change_pin))
            }

            if (guardState.activeMode == WatchMode.KIDS) {
                OutlinedButton(
                    onClick = onLockParentPanel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                        .testTag("settings_lock_parent_button")
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Khóa lại khu vực Phụ huynh")
                }
            }
        }

        UninstallProtectionCard(
            guardState = guardState,
            onToggleUninstallProtection = onToggleUninstallProtection,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onRequestPinUninstall = onRequestPinUninstall
        )

        AppVersionInfoCard(ownerName = guardState.parentOwnerName)
    }
}

@Composable
private fun UninstallProtectionCard(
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
                    "Bật để dùng chung mã PIN 8 số chuyển chế độ làm mật khẩu xác nhận khi gỡ KidShield TV trên TV"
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
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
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

@Composable
private fun AppVersionInfoCard(ownerName: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_version_card"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Info,
                contentDescription = "Thông tin phiên bản",
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Phiên bản ứng dụng: v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Phụ huynh quản lý: $ownerName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DeviceRoleCard(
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
private fun DurationChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val semantic = LocalKidShieldColors.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .height(48.dp)
            .tvFocusHighlight(shape = shape, focusedBorderColor = semantic.kidsSafe)
            .clip(shape)
            .background(if (selected) semantic.kidsSafeContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) semantic.kidsSafe else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = if (selected) semantic.kidsSafe else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun SettingToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.primary
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .tvFocusHighlight(shape = RoundedCornerShape(16.dp))
                .testTag(testTag)
        )
    }
}

@Composable
private fun PolicyRow(icon: ImageVector, text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
