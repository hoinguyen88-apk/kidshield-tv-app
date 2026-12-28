package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

@Composable
internal fun CompactTvPairingCard(
    remoteState: PhoneRemoteUiState,
    manualIpExpanded: Boolean,
    onToggleManualIp: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onConnectByPairingCode: (String) -> Unit,
    onRescan: () -> Unit,
    onHostChange: (String) -> Unit,
    onPortChange: (String) -> Unit,
    onConnect: (String, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val semantic = LocalKidShieldColors.current

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("compact_tv_pairing_card"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Kết nối với TV",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Điều khiển qua Wi-Fi nội bộ — không qua máy chủ trung gian",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "1. Mở KidShield trên TV",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "2. Bấm Hiện mã QR & Mã số ghép nối",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "3. Quét QR hoặc nhập 6 số bên dưới",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Button(
                onClick = onOpenQrScanner,
                enabled = !remoteState.isConnecting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = semantic.family,
                    contentColor = Color(0xFF0A0F2C)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                    .testTag("scan_qr_button")
            ) {
                Icon(Icons.Default.QrCodeScanner, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Quét mã QR", style = MaterialTheme.typography.labelLarge)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Text(
                    text = "hoặc nhập mã 6 số",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = remoteState.pairingCodeInput,
                    onValueChange = onPairingCodeChange,
                    placeholder = {
                        Text(
                            text = "539204",
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    textStyle = MaterialTheme.typography.titleMedium.copy(
                        textAlign = TextAlign.Center,
                        letterSpacing = 4.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("pairing_code_input")
                )
                FilledTonalButton(
                    onClick = { onConnectByPairingCode(remoteState.pairingCodeInput) },
                    enabled = remoteState.pairingCodeInput.length == 6 && !remoteState.isConnecting,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .height(54.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                        .testTag("connect_pairing_code_button")
                ) {
                    if (remoteState.isConnecting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Kết nối", maxLines = 1)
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
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (remoteState.isScanning) {
                            "Đang tìm TV trên Wi-Fi..."
                        } else {
                            "TV trên Wi-Fi (${remoteState.discoveredTvs.size})"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                TextButton(
                    onClick = onRescan,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                        .testTag("remote_rescan_button")
                ) {
                    if (remoteState.isScanning) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text("Quét lại")
                }
            }

            if (remoteState.discoveredTvs.isEmpty()) {
                if (remoteState.scanDiagnosticHint.isNotBlank()) {
                    Text(
                        text = remoteState.scanDiagnosticHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("remote_scan_subnet_hint")
                    )
                }
            } else {
                remoteState.discoveredTvs.forEach { tv ->
                    val isCurrentlyConnected = remoteState.connectedHost == tv.host
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onConnect(tv.host, tv.port) }
                            .testTag("discovered_tv_${tv.host}"),
                        color = if (isCurrentlyConnected) {
                            semantic.kidsSafeContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CastConnected,
                                    contentDescription = null,
                                    tint = semantic.kidsSafe,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column {
                                    Text(
                                        text = tv.deviceLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = tv.host,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                text = if (isCurrentlyConnected) "Đang nối" else "Kết nối ›",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isCurrentlyConnected) semantic.kidsSafe else MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            TextButton(
                onClick = onToggleManualIp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("toggle_manual_ip_button")
            ) {
                Text(
                    text = if (manualIpExpanded) "Ẩn nhập IP thủ công" else "Không thấy TV? Nhập IP thủ công",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (manualIpExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(visible = manualIpExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = remoteState.manualHost,
                            onValueChange = onHostChange,
                            label = { Text("IP của TV") },
                            placeholder = { Text("192.168.1.45") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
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
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("remote_port_input")
                        )
                    }
                    FilledTonalButton(
                        onClick = { onConnect(remoteState.manualHost, remoteState.manualPort.toIntOrNull() ?: 8745) },
                        enabled = !remoteState.isConnecting,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                            .testTag("remote_connect_button")
                    ) {
                        Text(if (remoteState.isConnecting) "Đang kết nối TV..." else "Kết nối IP này")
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
