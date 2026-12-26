package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.WeeklyReportUiState
import com.example.remote.RemoteTvStatus
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.WeeklyChartCanvas
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RemotePinAndConnectionSection(
    isConnected: Boolean,
    liveStatus: RemoteTvStatus?,
    remoteState: PhoneRemoteUiState,
    onStartResetPin: () -> Unit,
    onOpenQuickPairForPin: () -> Unit,
    onRemoteVerifyPin: () -> Unit,
    onToggleRemoteRequirePin: (Boolean) -> Unit,
    onDisconnect: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    val pinChanges = liveStatus?.pinChangeCount ?: 0
    val hasPinChanges = isConnected && pinChanges > 0
    val lastChangeFormatted = if (isConnected && (liveStatus?.lastPinChangedAtMillis ?: 0L) > 0L) {
        SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()).format(Date(liveStatus!!.lastPinChangedAtMillis))
    } else null

    if (isConnected && !liveStatus!!.isPinConfigured) {
        Surface(shape = MaterialTheme.shapes.small, color = semantic.warningContainer, modifier = Modifier.fillMaxWidth()) {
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
        color = if (hasPinChanges) semantic.warningContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth().testTag("remote_pin_change_report_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Default.Pin, contentDescription = null, tint = semantic.family, modifier = Modifier.size(20.dp))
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
                    checked = liveStatus?.requirePinForPairedPhone == true,
                    onCheckedChange = onToggleRemoteRequirePin,
                    modifier = Modifier.testTag("remote_toggle_require_pin_switch")
                )
            }
        }
    }

    val hasValidPairToken = isConnected && remoteState.connectedPairToken.isNotBlank()
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(
            onClick = { if (hasValidPairToken) onStartResetPin() else onOpenQuickPairForPin() },
            enabled = !remoteState.isConnecting,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            modifier = Modifier.weight(1f).heightIn(min = 50.dp)
                .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                .testTag("remote_reset_pin_button")
        ) {
            Icon(Icons.Default.LockReset, null, Modifier.size(18.dp))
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
                modifier = Modifier.weight(1f).heightIn(min = 50.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(25.dp))
                    .testTag("remote_verify_pin_button")
            ) {
                Icon(Icons.Default.Pin, null, Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Kiểm tra PIN", maxLines = 1)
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
            Surface(shape = MaterialTheme.shapes.small, color = semantic.warningContainer, modifier = Modifier.fillMaxWidth()) {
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
            modifier = Modifier.fillMaxWidth().height(48.dp)
                .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                .testTag("remote_disconnect_button")
        ) {
            Icon(Icons.Default.LinkOff, null, Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Ngắt kết nối với TV này")
        }
    } else {
        AnimatedVisibility(visible = remoteState.connectionError != null) {
            Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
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

@Composable
internal fun RemoteWeeklyReportCard(
    deviceName: String,
    report: WeeklyReportUiState,
    selectedDayIndex: Int,
    onSelectDay: (Int) -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text = "Báo cáo tuần từ $deviceName", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = "Trẻ em: ${report.totalKidsSeconds / 60} phút • Gia đình: ${report.totalFamilySeconds / 60} phút • Ngắt mạng: ${report.totalBlockEvents} lần",
                style = MaterialTheme.typography.bodyMedium,
                color = semantic.kidsSafe
            )
            WeeklyChartCanvas(days = report.days, selectedDayIndex = selectedDayIndex, onSelectDay = onSelectDay)
        }
    }
}
