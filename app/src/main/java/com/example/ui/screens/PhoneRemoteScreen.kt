package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.WatchMode
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.QrScannerDialog
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
fun PhoneRemoteScreen(
    guardState: GuardState,
    remoteState: PhoneRemoteUiState,
    onStartDiscovery: (Boolean) -> Unit,
    onStopDiscovery: () -> Unit,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onConnectByPairingCode: (String) -> Unit,
    onQrScanned: (String) -> Unit,
    onCameraPermissionDenied: () -> Unit,
    onConnect: (String, Int) -> Unit,
    onDisconnect: () -> Unit,
    onRemoteSwitchFamily: () -> Unit,
    onRemoteSwitchKids: () -> Unit,
    onRemoteGrantHour: () -> Unit,
    onRemoteFetchReport: () -> Unit,
    onRemotePowerOffTv: () -> Unit,
    onRemoteWakeTv: () -> Unit,
    onRemoteResetPin: () -> Unit,
    onRemoteUnlockFamilyWithPin: () -> Unit = {},
    onRemoteGrantHourWithPin: () -> Unit = {},
    onRemoteVerifyPin: () -> Unit = {},
    onToggleRemoteRequirePin: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    DisposableEffect(Unit) {
        onStartDiscovery(false)
        onDispose { onStopDiscovery() }
    }

    val context = LocalContext.current
    val semantic = LocalKidShieldColors.current
    var remoteDayIndex by remember { mutableIntStateOf(6) }
    var showManualIp by remember { mutableStateOf(false) }
    var showPairingWhenConnected by remember { mutableStateOf(false) }
    var showQrScanner by remember { mutableStateOf(false) }
    var showConfirmResetPinNoLock by remember { mutableStateOf(false) }
    var showQuickPairForPinDialog by remember { mutableStateOf(false) }
    var pendingPinResetAfterPair by remember { mutableStateOf(false) }

    val deviceCredentialLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) onRemoteResetPin()
    }

    val startResetPinWithPhoneAuth: () -> Unit = {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            @Suppress("DEPRECATION")
            val authIntent = km.createConfirmDeviceCredentialIntent(
                "Xác nhận chủ điện thoại",
                "Mở khóa để đặt lại mã PIN 8 số cho Xiaomi Google TV"
            )
            if (authIntent != null) deviceCredentialLauncher.launch(authIntent) else showConfirmResetPinNoLock = true
        } else {
            showConfirmResetPinNoLock = true
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) showQrScanner = true else onCameraPermissionDenied()
    }

    val openQrScanner: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) showQrScanner = true else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    if (showConfirmResetPinNoLock) {
        AlertDialog(
            onDismissRequest = { showConfirmResetPinNoLock = false },
            title = { Text("Đặt lại mã PIN 8 số cho TV?") },
            text = {
                Text("Mã PIN mới bạn nhập trên điện thoại sẽ thay thế ngay mã PIN hiện tại trên Xiaomi Google TV và được ghi nhận vào lịch sử thay đổi PIN.")
            },
            confirmButton = {
                Button(onClick = { showConfirmResetPinNoLock = false; onRemoteResetPin() }) {
                    Text("Tiếp tục đặt PIN mới")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmResetPinNoLock = false }) { Text("Hủy") }
            }
        )
    }

    LaunchedEffect(remoteState.connectedHost, remoteState.connectedPairToken, pendingPinResetAfterPair) {
        if (pendingPinResetAfterPair && remoteState.connectedHost != null && remoteState.connectedPairToken.isNotBlank()) {
            pendingPinResetAfterPair = false
            showQuickPairForPinDialog = false
            startResetPinWithPhoneAuth()
        }
    }

    if (showQuickPairForPinDialog) {
        QuickPairForPinDialog(
            remoteState = remoteState,
            onPairingCodeChange = onPairingCodeChange,
            onOpenQr = { pendingPinResetAfterPair = true; showQuickPairForPinDialog = false; openQrScanner() },
            onConfirmPair = { pendingPinResetAfterPair = true; onConnectByPairingCode(remoteState.pairingCodeInput) },
            onDismiss = { showQuickPairForPinDialog = false; pendingPinResetAfterPair = false }
        )
    }

    val liveStatus = remoteState.remoteStatus
    val isConnected = liveStatus != null && remoteState.connectedHost != null
    val isFamily = if (isConnected) liveStatus!!.activeMode == WatchMode.FAMILY else false

    LaunchedEffect(remoteState.connectedHost) {
        if (remoteState.connectedHost != null) {
            showPairingWhenConnected = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(semantic.familyContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PhoneAndroid, "Điều khiển TV từ điện thoại", tint = semantic.family, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Điều khiển Xiaomi TV", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
                Text(
                    text = if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) {
                        "Điện thoại Phụ huynh • v${BuildConfig.VERSION_NAME}"
                    } else {
                        "Kết nối TV cùng Wi-Fi • v${BuildConfig.VERSION_NAME}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!isConnected) {
            CompactTvPairingCard(
                remoteState = remoteState,
                manualIpExpanded = showManualIp,
                onToggleManualIp = { showManualIp = !showManualIp },
                onOpenQrScanner = openQrScanner,
                onPairingCodeChange = onPairingCodeChange,
                onConnectByPairingCode = onConnectByPairingCode,
                onRescan = { onStartDiscovery(true) },
                onHostChange = onHostChange,
                onPortChange = onPortChange,
                onConnect = onConnect
            )
        } else {
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("remote_tv_mode_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PhoneRemoteModeStatusHeader(isConnected = true, liveStatus = liveStatus)
                    ConnectedTvStatusBanner(
                        connectedStatus = liveStatus!!,
                        connectedPairToken = remoteState.connectedPairToken,
                        isFamily = isFamily,
                        onStartResetPin = startResetPinWithPhoneAuth,
                        onOpenQuickPairForPin = { showQuickPairForPinDialog = true },
                        onRemoteUnlockFamilyWithPin = onRemoteUnlockFamilyWithPin,
                        onRemoteGrantHourWithPin = onRemoteGrantHourWithPin
                    )
                    RemoteModeSwitchButtonsRow(
                        isConnected = true,
                        isFamily = isFamily,
                        liveStatus = liveStatus,
                        guardState = guardState,
                        onRemoteSwitchKids = onRemoteSwitchKids,
                        onRemoteSwitchFamily = onRemoteSwitchFamily
                    )
                    RemoteQuickActionsRow(
                        isConnected = true,
                        isStandbyBlackout = liveStatus.isTvStandbyBlackout,
                        remoteState = remoteState,
                        onRemoteGrantHour = onRemoteGrantHour,
                        onRemoteFetchReport = onRemoteFetchReport,
                        onRemotePowerOffTv = onRemotePowerOffTv,
                        onRemoteWakeTv = onRemoteWakeTv
                    )
                    RemotePinAndConnectionSection(
                        isConnected = true,
                        liveStatus = liveStatus,
                        remoteState = remoteState,
                        onStartResetPin = startResetPinWithPhoneAuth,
                        onOpenQuickPairForPin = { showQuickPairForPinDialog = true },
                        onRemoteVerifyPin = onRemoteVerifyPin,
                        onToggleRemoteRequirePin = onToggleRemoteRequirePin,
                        onDisconnect = onDisconnect
                    )
                }
            }

            val remoteReport = remoteState.remoteWeeklyReport
            AnimatedVisibility(visible = remoteReport != null) {
                if (remoteReport != null) {
                    RemoteWeeklyReportCard(
                        deviceName = liveStatus!!.deviceName,
                        report = remoteReport,
                        selectedDayIndex = remoteDayIndex,
                        onSelectDay = { remoteDayIndex = it }
                    )
                }
            }

            OutlinedButton(
                onClick = { showPairingWhenConnected = !showPairingWhenConnected },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("toggle_change_tv_pairing_button")
            ) {
                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (showPairingWhenConnected) "Ẩn phần ghép nối TV"
                    else "Đổi TV / Ghép nối TV khác"
                )
            }

            AnimatedVisibility(visible = showPairingWhenConnected) {
                CompactTvPairingCard(
                    remoteState = remoteState,
                    manualIpExpanded = showManualIp,
                    onToggleManualIp = { showManualIp = !showManualIp },
                    onOpenQrScanner = openQrScanner,
                    onPairingCodeChange = onPairingCodeChange,
                    onConnectByPairingCode = onConnectByPairingCode,
                    onRescan = { onStartDiscovery(true) },
                    onHostChange = onHostChange,
                    onPortChange = onPortChange,
                    onConnect = onConnect
                )
            }
        }

        Text(
            text = "KidShield TV 2.0 • Phiên bản v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp).testTag("remote_version_footer")
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onQrScanned = { rawText -> showQrScanner = false; onQrScanned(rawText) },
            onDismiss = { showQrScanner = false; pendingPinResetAfterPair = false }
        )
    }
}
