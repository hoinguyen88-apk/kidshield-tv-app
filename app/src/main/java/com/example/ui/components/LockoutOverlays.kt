package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.ui.theme.LocalKidShieldColors

@Composable
fun TvStandbyBlackoutOverlay(
    parentOwnerName: String,
    isOverlayPermissionGranted: Boolean,
    onUnlockWithPin: () -> Unit,
    onOpenParentSettings: () -> Unit
) {
    BackHandler {
        // Prevent children from backing out of the remote TV power-off lockout screen
    }

    val semantic = LocalKidShieldColors.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFA050814))
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PowerSettingsNew,
                contentDescription = "TV đã tắt từ xa",
                tint = semantic.locked,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = "TV đã được Phụ huynh tắt từ xa",
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xFF1E293B),
                modifier = Modifier.testTag("tv_standby_owner_badge")
            ) {
                Text(
                    text = "Phụ huynh quản lý: $parentOwnerName",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF38BDF8),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                    textAlign = TextAlign.Center
                )
            }
            Text(
                text = "Mạng TV đã ngắt, âm thanh đã tắt và toàn bộ ứng dụng/trò chơi đã bị khóa như khi hết giờ xem.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color(0xFFCBD5E1),
                textAlign = TextAlign.Center
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = semantic.lockedContainer
            ) {
                Text(
                    text = "Chờ Phụ huynh mở lại từ điện thoại hoặc nhập PIN 8 số",
                    style = MaterialTheme.typography.titleMedium,
                    color = semantic.locked,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }
            if (!isOverlayPermissionGranted) {
                Text(
                    text = "Mẹo: Phụ huynh hãy cấp quyền \"Hiển thị trên ứng dụng khác\" để đè khóa mọi game/app nếu bé bấm nút Home.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warning,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = onUnlockWithPin,
                modifier = Modifier
                    .height(52.dp)
                    .focusRequester(focusRequester)
                    .tvFocusHighlight(shape = RoundedCornerShape(26.dp), focusedBorderColor = Color.White)
                    .testTag("tv_standby_unlock_button")
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Mở lại TV (PIN 8 số)")
            }
            OutlinedButton(
                onClick = onOpenParentSettings,
                modifier = Modifier
                    .height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("tv_standby_parent_settings_button")
            ) {
                Text("Vào Cài đặt Phụ huynh (PIN 8 số)")
            }
            Text(
                text = "KidShield TV 2.0 • Phiên bản v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
fun TvKidsLockoutOverlay(
    guardState: GuardState,
    onUnlockToFamily: () -> Unit,
    onOpenParentSettings: () -> Unit
) {
    BackHandler {
        // Prevent children from backing out of the TV lockout screen
    }

    val semantic = LocalKidShieldColors.current
    val focusRequester = remember { FocusRequester() }
    val isCurfew = guardState.lockReason == LockReason.BEDTIME_CURFEW

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFA050814))
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.widthIn(max = 520.dp)
        ) {
            Icon(
                imageVector = Icons.Default.LockOpen,
                contentDescription = "TV đang khóa bảo vệ",
                tint = if (isCurfew) semantic.locked else semantic.warning,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = if (isCurfew) {
                    "Đã đến 21:00 – Giờ đi ngủ!"
                } else {
                    "Đã hết ${guardState.watchLimitMinutes} phút xem TV!"
                },
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                textAlign = TextAlign.Center
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = Color(0xFF1E293B),
                modifier = Modifier.testTag("tv_lockout_owner_badge")
            ) {
                Text(
                    text = "Phụ huynh quản lý: ${guardState.parentOwnerName}",
                    style = MaterialTheme.typography.titleSmall,
                    color = Color(0xFF38BDF8),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 7.dp),
                    textAlign = TextAlign.Center
                )
            }

            Text(
                text = if (isCurfew) {
                    "Mạng TV đã ngắt và toàn bộ ứng dụng/trò chơi đã dừng. TV sẽ tự mở lại lúc 06:00 sáng (Chế độ Trẻ em), hoặc Phụ huynh nhập PIN 8 số trên TV / Điện thoại."
                } else {
                    "Mạng TV đã ngắt, âm thanh đã tắt và toàn bộ ứng dụng/trò chơi đã bị khóa. Có thể nhập PIN 8 số trên Remote TV hoặc ngay trên Điện thoại Phụ huynh để mở khóa."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = Color(0xFFCBD5E1),
                textAlign = TextAlign.Center
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = if (isCurfew) semantic.lockedContainer else semantic.warningContainer
            ) {
                Text(
                    text = if (isCurfew) {
                        "Tự mở lại lúc 06:00 sáng • Giờ TV: ${guardState.currentClockFormatted}"
                    } else if (guardState.breakRemainingSeconds > 0) {
                        "Tự mở mạng lại (Chế độ Trẻ em) sau ${formatMinutesSeconds(guardState.breakRemainingSeconds)}"
                    } else {
                        "Đang chuẩn bị mở lại mạng cho phiên mới..."
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCurfew) semantic.locked else semantic.warning,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    textAlign = TextAlign.Center
                )
            }

            if (!guardState.isOverlayPermissionGranted) {
                Text(
                    text = "Mẹo: Phụ huynh hãy vào Cài đặt cấp quyền \"Hiển thị trên ứng dụng khác\" để khóa đè mọi game offline nếu bé bấm nút Home.",
                    style = MaterialTheme.typography.bodySmall,
                    color = semantic.warning,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Button(
                onClick = onUnlockToFamily,
                modifier = Modifier
                    .height(52.dp)
                    .focusRequester(focusRequester)
                    .tvFocusHighlight(shape = RoundedCornerShape(26.dp), focusedBorderColor = Color.White)
                    .testTag("tv_lockout_family_unlock_button")
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Mở Chế độ Gia đình (PIN 8 số)")
            }

            OutlinedButton(
                onClick = onOpenParentSettings,
                modifier = Modifier
                    .height(48.dp)
                    .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                    .testTag("tv_lockout_parent_settings_button")
            ) {
                Text("Vào Cài đặt Phụ huynh (PIN 8 số)")
            }

            Text(
                text = "KidShield TV 2.0 • Phiên bản v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center
            )
        }
    }
}
