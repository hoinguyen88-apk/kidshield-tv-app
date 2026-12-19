package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAlarm
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.QrScannerDialog
import com.example.ui.components.WeeklyChartCanvas
import com.example.ui.components.formatMinutesSeconds
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
    var showQrScanner by remember { mutableStateOf(false) }
    var showConfirmResetPinNoLock by remember { mutableStateOf(false) }
    var showQuickPairForPinDialog by remember { mutableStateOf(false) }
    var pendingPinResetAfterPair by remember { mutableStateOf(false) }

    val deviceCredentialLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            onRemoteResetPin()
        }
    }

    val startResetPinWithPhoneAuth: () -> Unit = {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            @Suppress("DEPRECATION")
            val authIntent = km.createConfirmDeviceCredentialIntent(
                "Xác nhận chủ điện thoại",
                "Mở khóa để đặt lại mã PIN 8 số cho Xiaomi Google TV"
            )
            if (authIntent != null) {
                deviceCredentialLauncher.launch(authIntent)
            } else {
                showConfirmResetPinNoLock = true
            }
        } else {
            showConfirmResetPinNoLock = true
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            showQrScanner = true
        } else {
            onCameraPermissionDenied()
        }
    }

    val openQrScanner: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            showQrScanner = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    if (showConfirmResetPinNoLock) {
        AlertDialog(
            onDismissRequest = { showConfirmResetPinNoLock = false },
            title = { Text("Đặt lại mã PIN 8 số cho TV?") },
            text = {
                Text("Mã PIN mới bạn nhập trên điện thoại sẽ thay thế ngay mã PIN hiện tại trên Xiaomi Google TV và được ghi nhận vào lịch sử thay đổi PIN.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmResetPinNoLock = false
                        onRemoteResetPin()
                    }
                ) {
                    Text("Tiếp tục đặt PIN mới")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmResetPinNoLock = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    LaunchedEffect(remoteState.connectedHost, remoteState.connectedPairToken, pendingPinResetAfterPair) {
        if (pendingPinResetAfterPair &&
            remoteState.connectedHost != null &&
            remoteState.connectedPairToken.isNotBlank()
        ) {
            pendingPinResetAfterPair = false
            showQuickPairForPinDialog = false
            startResetPinWithPhoneAuth()
        }
    }

    if (showQuickPairForPinDialog) {
        AlertDialog(
            onDismissRequest = {
                showQuickPairForPinDialog = false
                pendingPinResetAfterPair = false
            },
            title = { Text("Ghép nối để đặt mã PIN TV") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Để đặt hoặc đổi mã PIN 8 số cho TV từ điện thoại, hãy nhập mã ghép nối 6 số trên TV hoặc quét mã QR:",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedTextField(
                        value = remoteState.pairingCodeInput,
                        onValueChange = onPairingCodeChange,
                        label = { Text("Mã ghép nối 6 số trên TV") },
                        placeholder = { Text("539204") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_pair_pin_code_input")
                    )
                    if (remoteState.connectionError != null) {
                        Text(
                            text = remoteState.connectionError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            pendingPinResetAfterPair = true
                            showQuickPairForPinDialog = false
                            openQrScanner()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Quét mã QR trên màn hình TV")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingPinResetAfterPair = true
                        onConnectByPairingCode(remoteState.pairingCodeInput)
                    },
                    enabled = remoteState.pairingCodeInput.length == 6 && !remoteState.isConnecting
                ) {
                    Text(if (remoteState.isConnecting) "Đang ghép nối..." else "Ghép nối & Đặt PIN")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showQuickPairForPinDialog = false
                        pendingPinResetAfterPair = false
                    }
                ) {
                    Text("Đóng")
                }
            }
        )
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
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(semantic.familyContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PhoneAndroid,
                    contentDescription = "Điều khiển TV từ điện thoại",
                    tint = semantic.family,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Điều khiển Xiaomi TV",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) {
                        "Điện thoại Phụ huynh • v${BuildConfig.VERSION_NAME}"
                    } else {
                        "Kết nối TV cùng Wi-Fi • v${BuildConfig.VERSION_NAME}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) {
                        semantic.kidsSafe
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        // Always-visible TV Mode & Family Control Panel (works live when paired, clearly visible before pairing)
        val liveStatus = remoteState.remoteStatus
        val isConnected = liveStatus != null && remoteState.connectedHost != null
        val isFamily = if (isConnected) liveStatus!!.activeMode == WatchMode.FAMILY else false

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("remote_tv_mode_card"),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 4.dp
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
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
                                tint = when {
                                    !isConnected -> semantic.family
                                    liveStatus!!.isNetworkBlocked -> semantic.locked
                                    else -> semantic.kidsSafe
                                },
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = when {
                                    !isConnected -> "CHỜ GHÉP NỐI"
                                    liveStatus!!.isNetworkBlocked -> "NGẮT MẠNG"
                                    else -> "MẠNG MỞ"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = when {
                                    !isConnected -> semantic.family
                                    liveStatus!!.isNetworkBlocked -> semantic.locked
                                    else -> semantic.kidsSafe
                                }
                            )
                        }
                    }
                }

                if (isConnected) {
                    val connectedStatus = liveStatus!!
                    val isTrustedPair = remoteState.connectedPairToken.isNotBlank() &&
                        !connectedStatus.requirePinForPairedPhone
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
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
                                        isRemotePoweredOff ->
                                            "Đã ngắt mạng, tắt tiếng và đè màn hình khóa trên TV (chờ Phụ huynh mở lại)"
                                        isFamily -> "Mở khóa hoàn toàn cho cả gia đình"
                                        connectedStatus.lockReason == LockReason.BEDTIME_CURFEW ->
                                            "TV đã khóa giới nghiêm 21:00 (Điện thoại vẫn dùng bình thường)"
                                        isBreakCooldown ->
                                            "TV đã hết ${connectedStatus.watchLimitMinutes}p xem • Tự mở lại sau ${formatMinutesSeconds(connectedStatus.breakRemainingSeconds)}"
                                        connectedStatus.isKidsLockedOut ->
                                            "TV đã hết giờ xem & ngắt mạng (Điện thoại vẫn bình thường)"
                                        else ->
                                            "Xem ${connectedStatus.watchLimitMinutes}p • Nghỉ ${connectedStatus.breakDurationMinutes}p tự mở lại"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color(0xFFE2E8F0)
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                if (isRemotePoweredOff) {
                                    Text(
                                        text = "Đã tắt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.locked
                                    )
                                } else if (isBreakCooldown) {
                                    Text(
                                        text = "Chờ mở lại",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = semantic.warning
                                    )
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
                        val isCurfewLock = connectedStatus.lockReason == LockReason.BEDTIME_CURFEW
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = 1.5.dp,
                                    color = semantic.warning.copy(alpha = 0.7f),
                                    shape = MaterialTheme.shapes.medium
                                )
                                .testTag("remote_lockout_pin_unlock_card"),
                            shape = MaterialTheme.shapes.medium,
                            color = semantic.warningContainer.copy(alpha = 0.45f)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Pin,
                                        contentDescription = null,
                                        tint = semantic.warning,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text(
                                        text = "TV đang khóa màn hình — Nhập PIN 8 số trên Điện thoại",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = Color.White
                                    )
                                }
                                Text(
                                    text = if (!connectedStatus.isPinConfigured) {
                                        "TV chưa thiết lập mã PIN 8 số. Hãy tạo PIN ngay từ điện thoại để mở khóa & quản lý TV:"
                                    } else if (isCurfewLock) {
                                        "Đang trong khung giờ ngủ 21:00–06:00. Không cần dùng Remote TV — nhập PIN trên điện thoại để mở Chế độ Gia đình:"
                                    } else {
                                        "Không cần dùng Remote TV — nhập mã PIN 8 số ngay trên điện thoại để mở TV & xem tiếp:"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFE2E8F0)
                                )
                                if (!connectedStatus.isPinConfigured) {
                                    val canSetupPinNow = remoteState.connectedPairToken.isNotBlank()
                                    Button(
                                        onClick = {
                                            if (canSetupPinNow) {
                                                startResetPinWithPhoneAuth()
                                            } else {
                                                showQuickPairForPinDialog = true
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = semantic.warning,
                                            contentColor = Color(0xFF0A0F2C)
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("remote_lockout_setup_pin_button")
                                    ) {
                                        Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (canSetupPinNow) "Tạo mã PIN 8 số ngay" else "Ghép QR / 6 số để tạo PIN",
                                            maxLines = 1
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = onRemoteUnlockFamilyWithPin,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = semantic.family,
                                                contentColor = Color(0xFF0A0F2C)
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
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
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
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
                } else {
                    // Unpaired / Preview summary banner explicitly presenting Family Mode (unlimited) & Kids Mode
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = semantic.familyContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (remoteState.isConnecting) {
                                        "Đang tự kết nối tới Xiaomi TV trên Wi-Fi nhà..."
                                    } else {
                                        "Chế độ Gia đình • Không giới hạn (∞)"
                                    },
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                                Text(
                                    text = if (remoteState.isConnecting) {
                                        "Sau khi kết nối xong, bạn có thể nhập PIN 8 số mở khóa TV ngay tại đây"
                                    } else {
                                        "Cả nhà cùng xem tự do • Trẻ em: ${guardState.watchLimitMinutes}p/phiên, khóa 21:00"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFE2E8F0)
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            if (remoteState.isConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.5.dp,
                                    color = semantic.family
                                )
                            } else {
                                Text(
                                    text = "∞",
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = semantic.family
                                )
                            }
                        }
                    }
                }

                val limitMinutes = liveStatus?.watchLimitMinutes ?: guardState.watchLimitMinutes
                val kidsActive = isConnected && !isFamily &&
                    (liveStatus?.isKidsLockedOut != true) &&
                    (liveStatus?.isTvStandbyBlackout != true)
                val familyActive = isConnected && isFamily
                val glowTransition = rememberInfiniteTransition(label = "activeModeGlow")
                val glowAlpha by glowTransition.animateFloat(
                    initialValue = 0.45f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1000),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "glowPulse"
                )
                val kidsRingColor = semantic.kidsSafe
                val familyRingColor = Color(0xFFFDE047)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val kidsShape = RoundedCornerShape(24.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (kidsActive) {
                                    Modifier
                                        .drawBehind {
                                            drawRoundRect(
                                                color = kidsRingColor.copy(alpha = 0.38f * glowAlpha),
                                                cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                                                style = Stroke(width = 8.dp.toPx())
                                            )
                                        }
                                        .border(
                                            width = 2.5.dp,
                                            color = kidsRingColor.copy(alpha = 0.75f + 0.25f * glowAlpha),
                                            shape = kidsShape
                                        )
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Button(
                            onClick = onRemoteSwitchKids,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            border = if (!kidsActive && isConnected) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            } else {
                                null
                            },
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .tvFocusHighlight(shape = kidsShape)
                                .testTag("remote_switch_kids_button")
                        ) {
                            Icon(
                                imageVector = if (kidsActive) Icons.Default.CheckCircle else Icons.Default.ChildCare,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (kidsActive) "Đang Trẻ em (${limitMinutes}p)" else "Bật Trẻ em (${limitMinutes}p)",
                                maxLines = 1,
                                fontWeight = if (kidsActive) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }

                    val familyShape = RoundedCornerShape(24.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .then(
                                if (familyActive) {
                                    Modifier
                                        .drawBehind {
                                            drawRoundRect(
                                                color = familyRingColor.copy(alpha = 0.42f * glowAlpha),
                                                cornerRadius = CornerRadius(24.dp.toPx(), 24.dp.toPx()),
                                                style = Stroke(width = 8.dp.toPx())
                                            )
                                        }
                                        .border(
                                            width = 2.5.dp,
                                            color = familyRingColor.copy(alpha = 0.78f + 0.22f * glowAlpha),
                                            shape = familyShape
                                        )
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Button(
                            onClick = onRemoteSwitchFamily,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            border = if (!familyActive && isConnected) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                            } else {
                                null
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = when {
                                    familyActive -> semantic.family
                                    !isConnected -> semantic.family
                                    else -> MaterialTheme.colorScheme.surfaceVariant
                                },
                                contentColor = when {
                                    familyActive -> Color(0xFF0A0F2C)
                                    !isConnected -> Color(0xFF0A0F2C)
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 50.dp)
                                .tvFocusHighlight(shape = familyShape)
                                .testTag("remote_switch_family_button")
                        ) {
                            Icon(
                                imageVector = if (familyActive) Icons.Default.CheckCircle else Icons.Default.FamilyRestroom,
                                contentDescription = null,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Chế độ Gia đình",
                                maxLines = 1,
                                fontWeight = if (familyActive) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                if (isConnected) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onRemoteGrantHour,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                                .testTag("remote_grant_hour_button")
                        ) {
                            Icon(Icons.Default.AddAlarm, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Cấp thêm 1h", maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = onRemoteFetchReport,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                                .testTag("remote_fetch_report_button")
                        ) {
                            Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Báo cáo TV", maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onRemotePowerOffTv,
                            enabled = !remoteState.isConnecting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = semantic.locked,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(25.dp), focusedBorderColor = Color.White)
                                .testTag("remote_power_off_button")
                        ) {
                            Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Tắt TV ngay (1 chạm)")
                        }

                        if (liveStatus!!.isTvStandbyBlackout) {
                            FilledTonalButton(
                                onClick = onRemoteWakeTv,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                                    .testTag("remote_wake_tv_button")
                            ) {
                                Icon(Icons.Default.WbSunny, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Mở lại TV")
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onRemoteGrantHour,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                                .testTag("remote_grant_hour_button")
                        ) {
                            Icon(Icons.Default.AddAlarm, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Thêm 1h", maxLines = 1)
                        }

                        FilledTonalButton(
                            onClick = onRemoteFetchReport,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                                .testTag("remote_fetch_report_button")
                        ) {
                            Icon(Icons.Default.BarChart, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Báo cáo", maxLines = 1)
                        }

                        Button(
                            onClick = onRemotePowerOffTv,
                            enabled = !remoteState.isConnecting,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = semantic.locked,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(24.dp), focusedBorderColor = Color.White)
                                .testTag("remote_power_off_button")
                        ) {
                            Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Tắt TV", maxLines = 1)
                        }
                    }
                }

                // Always-visible TV PIN Change Report & Reset/Setup PIN Button
                run {
                    val pinChanges = liveStatus?.pinChangeCount ?: 0
                    val hasPinChanges = isConnected && pinChanges > 0
                    val lastChangeFormatted = if (isConnected && (liveStatus?.lastPinChangedAtMillis ?: 0L) > 0L) {
                        SimpleDateFormat("HH:mm dd/MM", Locale.getDefault())
                            .format(Date(liveStatus!!.lastPinChangedAtMillis))
                    } else {
                        null
                    }

                    if (isConnected && !liveStatus!!.isPinConfigured) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = semantic.warningContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "TV chưa thiết lập mã PIN 8 số — Bấm nút bên dưới để tạo mã PIN ngay từ điện thoại.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.warning,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (hasPinChanges) {
                            semantic.warningContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remote_pin_change_report_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = if (hasPinChanges) semantic.warning else semantic.kidsSafe,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        !isConnected -> "Báo cáo thay đổi mã PIN TV: Chờ kết nối TV"
                                        !liveStatus!!.isPinConfigured -> "Mã PIN TV: Chưa thiết lập"
                                        pinChanges > 0 -> "Báo cáo thay đổi mã PIN TV: $pinChanges lần"
                                        else -> "Mã PIN 8 số TV: Đã thiết lập & sẵn sàng"
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (hasPinChanges) semantic.warning else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = when {
                                        !isConnected -> "Ghép nối với TV để xem số lần và nguồn thay đổi mã PIN"
                                        lastChangeFormatted != null -> {
                                            val src = liveStatus!!.lastPinChangedSource.ifBlank { "Trên TV" }
                                            "Lần gần nhất: $lastChangeFormatted ($src)"
                                        }
                                        liveStatus?.isPinConfigured == true -> "Đã lưu mã PIN trên TV (chưa có lần đổi lại nào)"
                                        else -> "Chưa có mã PIN trên TV — hãy tạo mã PIN mới bên dưới"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (isConnected) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Pin,
                                    contentDescription = null,
                                    tint = semantic.family,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Luôn hỏi PIN 8 số khi đổi chế độ trên Điện thoại",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = if (liveStatus!!.requirePinForPairedPhone) {
                                            "Đang bật — Mọi nút đổi chế độ trên ĐT đều hỏi lại PIN 8 số"
                                        } else {
                                            "Đang tắt — Bấm 1 chạm để đổi (vẫn có thể nhập PIN ở khung khóa TV)"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = liveStatus.requirePinForPairedPhone,
                                    onCheckedChange = onToggleRemoteRequirePin,
                                    modifier = Modifier.testTag("remote_toggle_require_pin_switch")
                                )
                            }
                        }
                    }

                    val hasValidPairToken = isConnected && remoteState.connectedPairToken.isNotBlank()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = {
                                if (hasValidPairToken) {
                                    startResetPinWithPhoneAuth()
                                } else {
                                    showQuickPairForPinDialog = true
                                }
                            },
                            enabled = !remoteState.isConnecting,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                                .testTag("remote_reset_pin_button")
                        ) {
                            Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    isConnected && !liveStatus!!.isPinConfigured -> "Tạo PIN 8 số"
                                    hasValidPairToken -> "Đặt lại PIN TV"
                                    else -> "Đặt PIN (Ghép QR)"
                                },
                                maxLines = 1
                            )
                        }

                        if (isConnected && liveStatus!!.isPinConfigured) {
                            OutlinedButton(
                                onClick = onRemoteVerifyPin,
                                enabled = !remoteState.isConnecting,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                                    .testTag("remote_verify_pin_button")
                            ) {
                                Icon(Icons.Default.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Kiểm tra PIN", maxLines = 1)
                            }
                        }
                    }
                }

                if (isConnected) {
                    val connectedStatus = liveStatus!!
                    Text(
                        text = if (connectedStatus.isDeviceAdminActive) {
                            "Quyền tắt màn hình TV (Device Admin): Đã bật — bấm Tắt TV sẽ đưa màn hình vào chế độ ngủ ngay."
                        } else {
                            "Chưa bật Device Admin trên TV — bấm Tắt TV sẽ ngắt mạng, tắt tiếng và đưa TV về màn hình đen chờ (bật Device Admin trên TV để tắt màn hình cứng)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (!connectedStatus.isOverlayPermissionGranted) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = semantic.warningContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Lưu ý: TV chưa cấp quyền \"Hiển thị trên ứng dụng khác\" — hãy mở Cài đặt trên TV để bật, giúp khóa cả game offline khi hết giờ.",
                                style = MaterialTheme.typography.bodySmall,
                                color = semantic.warning,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                            .testTag("remote_disconnect_button")
                    ) {
                        Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Ngắt kết nối với TV này")
                    }
                } else {
                    AnimatedVisibility(visible = remoteState.connectionError != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = remoteState.connectionError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isConnected) {
            val remoteReport = remoteState.remoteWeeklyReport
            AnimatedVisibility(visible = remoteReport != null) {
                if (remoteReport != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 3.dp
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "Báo cáo tuần từ ${liveStatus!!.deviceName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Trẻ em: ${remoteReport.totalKidsSeconds / 60} phút • Gia đình: ${remoteReport.totalFamilySeconds / 60} phút • Ngắt mạng: ${remoteReport.totalBlockEvents} lần",
                                style = MaterialTheme.typography.bodyMedium,
                                color = semantic.kidsSafe
                            )
                            WeeklyChartCanvas(
                                days = remoteReport.days,
                                selectedDayIndex = remoteDayIndex,
                                onSelectDay = { remoteDayIndex = it }
                            )
                        }
                    }
                }
            }
        }

        // Quick QR & 6-Digit Pairing Card
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = null,
                        tint = semantic.family
                    )
                    Text(
                        text = "Ghép nối nhanh bằng QR hoặc Mã 6 số",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Text(
                    text = "Mở \"Hiện mã QR & Mã số\" trên TV rồi quét hoặc nhập 6 số:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = openQrScanner,
                    enabled = !remoteState.isConnecting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = semantic.family,
                        contentColor = Color(0xFF0A0F2C)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("scan_qr_button")
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Quét mã QR trên màn hình TV")
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = remoteState.pairingCodeInput,
                        onValueChange = onPairingCodeChange,
                        label = { Text("Mã ghép nối 6 số trên màn hình TV") },
                        placeholder = { Text("539204") },
                        leadingIcon = {
                            Icon(Icons.Default.Pin, contentDescription = null)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pairing_code_input")
                    )

                    FilledTonalButton(
                        onClick = { onConnectByPairingCode(remoteState.pairingCodeInput) },
                        enabled = remoteState.pairingCodeInput.length == 6 && !remoteState.isConnecting,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                            .testTag("connect_pairing_code_button")
                    ) {
                        if (remoteState.isConnecting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Đang kết nối TV...")
                        } else {
                            Text("Kết nối bằng mã 6 số")
                        }
                    }
                }

                AnimatedVisibility(visible = remoteState.connectionError != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = remoteState.connectionError.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // Fast 1-Tap Auto Discovery Card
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
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Radar,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "TV trên Wi-Fi nhà",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    FilledTonalButton(
                        onClick = { onStartDiscovery(true) },
                        modifier = Modifier
                            .height(48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                            .testTag("remote_rescan_button")
                    ) {
                        if (remoteState.isScanning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text("Quét lại")
                    }
                }

                if (remoteState.discoveredTvs.isEmpty()) {
                    Text(
                        text = if (remoteState.isScanning) {
                            "Đang quét toàn bộ Wi-Fi nhà để tìm Xiaomi Google TV..."
                        } else {
                            "Chưa tìm thấy TV trên Wi-Fi hiện tại. Kiểm tra TV đang mở cùng Wi-Fi, rồi bấm Quét lại hoặc dùng QR / Mã 6 số."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (remoteState.scanDiagnosticHint.isNotBlank()) {
                        Text(
                            text = remoteState.scanDiagnosticHint,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("remote_scan_subnet_hint")
                        )
                    }
                } else {
                    remoteState.discoveredTvs.forEach { tv ->
                        val isCurrentlyConnected = remoteState.connectedHost == tv.host
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onConnect(tv.host, tv.port) }
                                .testTag("discovered_tv_${tv.host}"),
                            color = if (isCurrentlyConnected) {
                                semantic.kidsSafeContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.CastConnected, contentDescription = null, tint = semantic.kidsSafe)
                                    Column {
                                        Text(
                                            text = tv.deviceLabel,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = tv.host,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    text = if (isCurrentlyConnected) "Đang kết nối" else "Kết nối ngay",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isCurrentlyConnected) semantic.kidsSafe else MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Collapsible Quick IP Fallback
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                TextButton(
                    onClick = { showManualIp = !showManualIp },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("toggle_manual_ip_button")
                ) {
                    Text(
                        text = "Không tự thấy TV? Nhập nhanh IP trên màn hình TV",
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (showManualIp) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }

                AnimatedVisibility(visible = showManualIp) {
                    Column(
                        modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedTextField(
                                value = remoteState.manualHost,
                                onValueChange = onHostChange,
                                label = { Text("IP của TV") },
                                placeholder = { Text("192.168.1.45") },
                                singleLine = true,
                                modifier = Modifier
                                    .weight(2f)
                                    .testTag("remote_host_input")
                            )
                            OutlinedTextField(
                                value = remoteState.manualPort,
                                onValueChange = onPortChange,
                                label = { Text("Cổng") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("remote_port_input")
                            )
                        }

                        if (remoteState.connectionError != null) {
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.errorContainer
                            ) {
                                Text(
                                    text = remoteState.connectionError,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val port = remoteState.manualPort.toIntOrNull() ?: 8745
                                onConnect(remoteState.manualHost, port)
                            },
                            enabled = !remoteState.isConnecting,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                                .testTag("remote_connect_button")
                        ) {
                            if (remoteState.isConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (remoteState.isConnecting) "Đang kết nối TV..." else "Kết nối Xiaomi TV")
                        }
                    }
                }
            }
        }

        Text(
            text = "KidShield TV • Phiên bản v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(vertical = 4.dp)
                .testTag("remote_version_footer")
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onQrScanned = { rawText ->
                showQrScanner = false
                onQrScanned(rawText)
            },
            onDismiss = {
                showQrScanner = false
                pendingPinResetAfterPair = false
            }
        )
    }
}
