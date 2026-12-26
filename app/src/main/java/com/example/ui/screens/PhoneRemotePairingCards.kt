package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun QuickPairQrCodeCard(
    remoteState: PhoneRemoteUiState,
    onOpenQrScanner: () -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onConnectByPairingCode: (String) -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, tint = semantic.family)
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
                onClick = onOpenQrScanner,
                enabled = !remoteState.isConnecting,
                colors = ButtonDefaults.buttonColors(containerColor = semantic.family, contentColor = Color(0xFF0A0F2C)),
                modifier = Modifier.fillMaxWidth().height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("scan_qr_button")
            ) {
                Icon(Icons.Default.QrCodeScanner, null, Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Quét mã QR trên màn hình TV")
            }
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = remoteState.pairingCodeInput,
                    onValueChange = onPairingCodeChange,
                    label = { Text("Mã ghép nối 6 số trên màn hình TV") },
                    placeholder = { Text("539204") },
                    leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth().testTag("pairing_code_input")
                )
                FilledTonalButton(
                    onClick = { onConnectByPairingCode(remoteState.pairingCodeInput) },
                    enabled = remoteState.pairingCodeInput.length == 6 && !remoteState.isConnecting,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("connect_pairing_code_button")
                ) {
                    if (remoteState.isConnecting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Đang kết nối TV...")
                    } else {
                        Text("Kết nối bằng mã 6 số")
                    }
                }
            }
            AnimatedVisibility(visible = remoteState.connectionError != null) {
                Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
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
}

@Composable
internal fun LanDiscoveryCard(
    remoteState: PhoneRemoteUiState,
    onRescan: () -> Unit,
    onConnect: (String, Int) -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    Icon(Icons.Default.Radar, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(text = "TV trên Wi-Fi nhà", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                }
                FilledTonalButton(
                    onClick = onRescan,
                    modifier = Modifier.height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .testTag("remote_rescan_button")
                ) {
                    if (remoteState.isScanning) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(Icons.Default.Refresh, null, Modifier.size(16.dp))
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
                        color = if (isCurrentlyConnected) semantic.kidsSafeContainer else MaterialTheme.colorScheme.surfaceVariant
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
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
                                    Text(tv.deviceLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                                    Text(tv.host, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
}

@Composable
internal fun ManualIpFallbackCard(
    remoteState: PhoneRemoteUiState,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onConnect: (String, Int) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            TextButton(
                onClick = onToggleExpanded,
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("toggle_manual_ip_button")
            ) {
                Text(text = "Không tự thấy TV? Nhập nhanh IP trên màn hình TV", modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 8.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = remoteState.manualHost,
                            onValueChange = onHostChange,
                            label = { Text("IP của TV") },
                            placeholder = { Text("192.168.1.45") },
                            singleLine = true,
                            modifier = Modifier.weight(2f).testTag("remote_host_input")
                        )
                        OutlinedTextField(
                            value = remoteState.manualPort,
                            onValueChange = onPortChange,
                            label = { Text("Cổng") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f).testTag("remote_port_input")
                        )
                    }
                    if (remoteState.connectionError != null) {
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
                            Text(
                                text = remoteState.connectionError,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                    Button(
                        onClick = { onConnect(remoteState.manualHost, remoteState.manualPort.toIntOrNull() ?: 8745) },
                        enabled = !remoteState.isConnecting,
                        modifier = Modifier.fillMaxWidth().height(50.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                            .testTag("remote_connect_button")
                    ) {
                        if (remoteState.isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(if (remoteState.isConnecting) "Đang kết nối TV..." else "Kết nối Xiaomi TV")
                    }
                }
            }
        }
    }
}

@Composable
internal fun QuickPairForPinDialog(
    remoteState: PhoneRemoteUiState,
    onPairingCodeChange: (String) -> Unit,
    onOpenQr: () -> Unit,
    onConfirmPair: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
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
                    modifier = Modifier.fillMaxWidth().testTag("quick_pair_pin_code_input")
                )
                if (remoteState.connectionError != null) {
                    Text(remoteState.connectionError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(onClick = onOpenQr, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Icon(Icons.Default.QrCodeScanner, null, Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Quét mã QR trên màn hình TV")
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirmPair, enabled = remoteState.pairingCodeInput.length == 6 && !remoteState.isConnecting) {
                Text(if (remoteState.isConnecting) "Đang ghép nối..." else "Ghép nối & Đặt PIN")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Đóng") }
        }
    )
}
