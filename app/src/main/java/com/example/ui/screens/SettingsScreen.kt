package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.WatchMode
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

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
    remoteState: PhoneRemoteUiState = PhoneRemoteUiState(),
    onRemoteSendMessage: (String, () -> Unit) -> Unit = { _, _ -> },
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

        DeviceRoleCard(currentRole = guardState.deviceRole, isTvHardware = guardState.isTvDevice)

        if (isParentRemote) {
            val liveStatus = remoteState.remoteStatus
            val isRemoteConnected = liveStatus != null && remoteState.connectedHost != null
            if (isRemoteConnected) {
                RemoteSendMessageCard(
                    isConnected = true,
                    liveStatus = liveStatus,
                    remoteState = remoteState,
                    onSendMessage = onRemoteSendMessage
                )
            }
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
                            (if (!isRemoteConnected) {
                                "• Sau khi kết nối TV ở tab Điều khiển TV, khung Gửi lời nhắn lên TV sẽ tự hiện ở trên cùng mục này.\n"
                            } else "") +
                            "• Khóa mật khẩu chống gỡ chỉ áp dụng trên TV (cài đặt trong Cài đặt trên TV); bạn có thể gỡ ứng dụng trên điện thoại bình thường bất cứ lúc nào.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            AppVersionInfoCard(ownerName = guardState.parentOwnerName)
            return@Column
        }

        VpnProtectionCard(
            isVpnPermissionGranted = guardState.isVpnPermissionGranted,
            onRequestVpnPermission = onRequestVpnPermission
        )
        OverlayBlockerCard(
            isOverlayPermissionGranted = guardState.isOverlayPermissionGranted,
            onRequestOverlayPermission = onRequestOverlayPermission
        )
        DeviceAdminCard(
            guardState = guardState,
            onRequestDeviceAdmin = onRequestDeviceAdmin,
            onOpenAppBatterySettings = onOpenAppBatterySettings
        )
        AntiCleanerCard(
            isIgnoringBatteryOptimizations = guardState.isIgnoringBatteryOptimizations,
            onOpenAppBatterySettings = onOpenAppBatterySettings
        )
        WatchBreakCycleCard(
            guardState = guardState,
            onUpdateWatchAndBreakMinutes = onUpdateWatchAndBreakMinutes
        )
        SecurityTogglesCard(
            guardState = guardState,
            onToggleTvServer = onToggleTvServer,
            onToggleRequirePinForPairedPhone = onToggleRequirePinForPairedPhone,
            onToggleAutoSleepOnLockout = onToggleAutoSleepOnLockout,
            onToggleShuffledKeypad = onToggleShuffledKeypad,
            onToggleLockToKidsOnBoot = onToggleLockToKidsOnBoot
        )
        PolicyOverviewCard(guardState = guardState)
        ParentOwnerCard(
            currentOwnerName = guardState.parentOwnerName,
            onUpdateParentOwnerName = onUpdateParentOwnerName
        )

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
