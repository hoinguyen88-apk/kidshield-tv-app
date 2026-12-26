package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.data.model.GuardState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun WatchBreakCycleCard(
    guardState: GuardState,
    onUpdateWatchAndBreakMinutes: (Int, Int) -> Unit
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
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(imageVector = Icons.Default.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
}

@Composable
internal fun SecurityTogglesCard(
    guardState: GuardState,
    onToggleTvServer: (Boolean) -> Unit,
    onToggleRequirePinForPairedPhone: (Boolean) -> Unit,
    onToggleAutoSleepOnLockout: (Boolean) -> Unit,
    onToggleShuffledKeypad: (Boolean) -> Unit,
    onToggleLockToKidsOnBoot: (Boolean) -> Unit
) {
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
}

@Composable
internal fun PolicyOverviewCard(guardState: GuardState) {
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
}

@Composable
internal fun ParentOwnerCard(
    currentOwnerName: String,
    onUpdateParentOwnerName: (String) -> Unit
) {
    var ownerInput by remember(currentOwnerName) { mutableStateOf(currentOwnerName) }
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
                Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
}

@Composable
internal fun AppVersionInfoCard(ownerName: String) {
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
                    text = "KidShield TV 2.0 • v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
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
internal fun SettingToggleRow(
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
        Icon(imageVector = icon, contentDescription = title, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
