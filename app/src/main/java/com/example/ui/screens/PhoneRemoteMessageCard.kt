package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.repository.WatchGuardRepository
import com.example.remote.RemoteTvStatus
import com.example.ui.PhoneRemoteUiState
import com.example.ui.components.tvFocusHighlight
import com.example.ui.theme.LocalKidShieldColors

private val QUICK_PARENT_MESSAGES = listOf(
    "Còn 1 phút nữa nhé!",
    "Tắt TV đi ngủ thôi con!",
    "Ăn cơm thôi con ơi!"
)

@Composable
internal fun RemoteSendMessageCard(
    isConnected: Boolean,
    liveStatus: RemoteTvStatus?,
    remoteState: PhoneRemoteUiState,
    onSendMessage: (String, () -> Unit) -> Unit
) {
    val semantic = LocalKidShieldColors.current
    var draftMessage by remember { mutableStateOf("") }
    val hasPairToken = remoteState.connectedPairToken.isNotBlank()
    val canSend = isConnected && hasPairToken && draftMessage.isNotBlank() && !remoteState.isConnecting

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("remote_send_message_card"),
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
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(semantic.familyContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Campaign,
                        contentDescription = "Gửi lời nhắn lên TV",
                        tint = semantic.family,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Gửi lời nhắn lên màn hình TV",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Hiển thị nổi 20 giây trên góc trên TV • Không cắt mạng",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QUICK_PARENT_MESSAGES.forEachIndexed { index, preset ->
                    FilterChip(
                        selected = draftMessage == preset,
                        onClick = { draftMessage = preset },
                        label = { Text(preset, maxLines = 1) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                            .testTag("remote_message_preset_$index")
                    )
                }
            }

            OutlinedTextField(
                value = draftMessage,
                onValueChange = { draftMessage = it.take(WatchGuardRepository.MAX_PARENT_MESSAGE_LENGTH) },
                label = { Text("Lời nhắn gửi bé") },
                placeholder = { Text("Ví dụ: Con ơi xem nốt tập này rồi nghỉ nhé!") },
                supportingText = {
                    Text("${draftMessage.length}/${WatchGuardRepository.MAX_PARENT_MESSAGE_LENGTH} ký tự")
                },
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("remote_message_input")
            )

            if (isConnected && liveStatus != null && !liveStatus.isOverlayPermissionGranted) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = semantic.warningContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Lưu ý: Cần bật quyền \"Hiển thị trên ứng dụng khác\" trên TV để lời nhắn nổi lên trên YouTube/Netflix.",
                        style = MaterialTheme.typography.bodySmall,
                        color = semantic.warning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (!isConnected || !hasPairToken) {
                Text(
                    text = if (!isConnected) {
                        "Kết nối với TV qua Wi-Fi để gửi lời nhắn trực tiếp lên màn hình."
                    } else {
                        "Hãy ghép nối bằng QR hoặc mã 6 số để gửi lời nhắn lên TV."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Button(
                onClick = {
                    onSendMessage(draftMessage) { draftMessage = "" }
                },
                enabled = canSend,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("remote_send_message_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Gửi lời nhắn lên TV")
            }
        }
    }
}
