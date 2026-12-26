package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.security.PinCryptoHelper
import com.example.ui.PinAction
import com.example.ui.PinModalState
import com.example.ui.PinStep
import com.example.ui.theme.LocalKidShieldColors

@Composable
fun EncryptedPinDialog(
    state: PinModalState,
    shuffledKeypadEnabled: Boolean,
    cooldownSeconds: Int,
    isTvDevice: Boolean = true,
    onDigitPress: (Int) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit,
    onRetrySubmit: () -> Unit = {},
    onDismiss: () -> Unit
) {
    if (!state.isVisible) return

    val semantic = LocalKidShieldColors.current
    val firstKeyFocusRequester = remember { FocusRequester() }
    val showStealthToggle = isTvDevice && !state.isRemoteVerification
    var stealthMode by remember(state.isVisible, showStealthToggle) { mutableStateOf(false) }
    val allowShowDigitsOnPhone = !isTvDevice
    var showDigitsOnPhone by remember(state.isVisible, state.step) { mutableStateOf(false) }

    val (titleText, subtitleText, titleRes) = resolvePinDialogCopy(state)

    LaunchedEffect(state.isVisible, state.step) {
        runCatching { firstKeyFocusRequester.requestFocus() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    handlePinKeyEvent(event.nativeKeyEvent.repeatCount, event.type, event.key, onDigitPress, onBackspace)
                },
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PinDialogHeader(
                    state = state,
                    titleRes = titleRes,
                    showStealthToggle = showStealthToggle,
                    stealthMode = stealthMode,
                    onToggleStealth = { stealthMode = !stealthMode },
                    allowShowDigitsOnPhone = allowShowDigitsOnPhone,
                    showDigitsOnPhone = showDigitsOnPhone,
                    onToggleShowDigits = { showDigitsOnPhone = !showDigitsOnPhone },
                    onDismiss = onDismiss
                )

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitleText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(16.dp))

                PinDotsRow(
                    enteredInput = state.enteredInput,
                    hasError = state.errorMessage != null,
                    revealDigits = allowShowDigitsOnPhone && showDigitsOnPhone
                )

                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.EnhancedEncryption,
                            contentDescription = "Mã hóa ký tự",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = state.maskedDigestPreview,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (shuffledKeypadEnabled && state.isKeypadShuffled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = null,
                            tint = semantic.kidsSafe,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Đã xáo trộn ngẫu nhiên vị trí phím khi mở hộp thoại",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.kidsSafe
                        )
                    }
                }

                if (state.isSubmitting) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Đang lưu mã PIN xuống Xiaomi TV...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = semantic.family
                        )
                    }
                }

                val effectiveCooldown = if (state.isRemoteVerification) 0 else cooldownSeconds
                if (state.errorMessage != null || effectiveCooldown > 0) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val errText = if (effectiveCooldown > 0 && state.step == PinStep.ENTER_CURRENT) {
                        stringResource(R.string.pin_error_cooldown, effectiveCooldown)
                    } else {
                        state.errorMessage.orEmpty()
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            text = errText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            textAlign = TextAlign.Center
                        )
                    }

                    val canRetryRemoteSave = !state.isSubmitting &&
                        state.action == PinAction.REMOTE_RESET_PIN &&
                        state.step == PinStep.CONFIRM_NEW &&
                        state.enteredInput.length == PinCryptoHelper.PIN_LENGTH &&
                        state.enteredInput == state.pendingNewPin
                    if (canRetryRemoteSave) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = onRetrySubmit,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("pin_retry_remote_button")
                        ) {
                            Text("Thử gửi lại lên TV")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                val keypadEnabled = !state.isSubmitting &&
                    !(effectiveCooldown > 0 && state.step == PinStep.ENTER_CURRENT)
                PinKeypadGrid(
                    digits = state.shuffledDigits.ifEmpty { listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 0) },
                    enabled = keypadEnabled,
                    hasInput = state.enteredInput.isNotEmpty(),
                    stealthMode = stealthMode,
                    firstKeyFocusRequester = firstKeyFocusRequester,
                    onDigitPress = onDigitPress,
                    onBackspace = onBackspace,
                    onClear = onClear
                )

                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "Dùng phím ▲▼◄► + OK trên Remote Xiaomi TV hoặc chạm để nhập",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .tvFocusHighlight(shape = RoundedCornerShape(12.dp))
                        .testTag("pin_cancel_button")
                ) {
                    Text(text = stringResource(R.string.pin_cancel))
                }
            }
        }
    }
}

@Composable
private fun PinDialogHeader(
    state: PinModalState,
    titleRes: Int,
    showStealthToggle: Boolean,
    stealthMode: Boolean,
    onToggleStealth: () -> Unit,
    allowShowDigitsOnPhone: Boolean,
    showDigitsOnPhone: Boolean,
    onToggleShowDigits: () -> Unit,
    onDismiss: () -> Unit
) {
    val semantic = LocalKidShieldColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(semantic.familyContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.step == PinStep.ENTER_CURRENT) Icons.Default.Lock else Icons.Default.VerifiedUser,
                    contentDescription = stringResource(titleRes),
                    tint = semantic.family,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = if (state.isRemoteVerification) "ĐIỀU KHIỂN TV • PIN 8 SỐ" else "PIN 8 SỐ BẢO MẬT",
                style = MaterialTheme.typography.labelMedium,
                color = semantic.family
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (showStealthToggle) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (stealthMode) semantic.kidsSafeContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .height(48.dp)
                        .tvFocusHighlight(shape = RoundedCornerShape(24.dp))
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onToggleStealth)
                        .testTag("pin_stealth_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VisibilityOff,
                            contentDescription = "Chế độ kín đáo giảm lộ phím",
                            tint = if (stealthMode) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (stealthMode) "Gạch chân 1s" else "Viền sáng",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (stealthMode) semantic.kidsSafe else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (allowShowDigitsOnPhone) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (showDigitsOnPhone) semantic.familyContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .height(48.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .clickable(onClick = onToggleShowDigits)
                        .testTag("pin_phone_show_digits_toggle")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (showDigitsOnPhone) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                            contentDescription = if (showDigitsOnPhone) "Ẩn số" else "Hiện số",
                            tint = if (showDigitsOnPhone) semantic.family else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (showDigitsOnPhone) "Ẩn số" else "Hiện số",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (showDigitsOnPhone) semantic.family else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .tvFocusHighlight(shape = CircleShape)
                    .testTag("pin_close_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.pin_cancel),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PinDotsRow(enteredInput: String, hasError: Boolean, revealDigits: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(PinCryptoHelper.PIN_LENGTH) { index ->
            val isFilled = index < enteredInput.length
            val scale by animateFloatAsState(
                targetValue = if (isFilled) 1.1f else 1.0f,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "pinDotScale"
            )
            val dotBg by animateColorAsState(
                targetValue = when {
                    hasError -> MaterialTheme.colorScheme.errorContainer
                    isFilled -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.surfaceVariant
                },
                label = "pinDotBg"
            )
            val borderColor = when {
                hasError -> MaterialTheme.colorScheme.error
                isFilled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .scale(scale)
                    .clip(RoundedCornerShape(10.dp))
                    .background(dotBg)
                    .border(1.5.dp, borderColor, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (isFilled) {
                    if (revealDigits) {
                        Text(
                            text = enteredInput[index].toString(),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onPrimary)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PinKeypadGrid(
    digits: List<Int>,
    enabled: Boolean,
    hasInput: Boolean,
    stealthMode: Boolean,
    firstKeyFocusRequester: FocusRequester,
    onDigitPress: (Int) -> Unit,
    onBackspace: () -> Unit,
    onClear: () -> Unit
) {
    val rows = listOf(digits.subList(0, 3), digits.subList(3, 6), digits.subList(6, 9))
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        rows.forEachIndexed { rowIdx, rowDigits ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                rowDigits.forEachIndexed { colIdx, digit ->
                    key(rowIdx, colIdx) {
                        PinDigitButton(
                            digit = digit,
                            enabled = enabled,
                            stealthMode = stealthMode,
                            onClick = { onDigitPress(digit) },
                            modifier = if (rowIdx == 0 && colIdx == 0) {
                                Modifier.focusRequester(firstKeyFocusRequester)
                            } else {
                                Modifier
                            }
                        )
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PinActionButton(
                onClick = onClear,
                enabled = enabled && hasInput,
                stealthMode = stealthMode,
                tag = "pin_clear_button"
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Xóa hết",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            PinDigitButton(
                digit = digits[9],
                enabled = enabled,
                stealthMode = stealthMode,
                onClick = { onDigitPress(digits[9]) }
            )
            PinActionButton(
                onClick = onBackspace,
                enabled = enabled && hasInput,
                stealthMode = stealthMode,
                tag = "pin_backspace_button"
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Backspace,
                    contentDescription = stringResource(R.string.pin_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun handlePinKeyEvent(
    repeatCount: Int,
    type: KeyEventType,
    key: Key,
    onDigitPress: (Int) -> Unit,
    onBackspace: () -> Unit
): Boolean {
    if (repeatCount > 0) {
        if (key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter ||
            key == Key.Backspace || key == Key.Delete || mapKeyToDigit(key) != null
        ) {
            return true
        }
    }
    if (type == KeyEventType.KeyDown) {
        val digit = mapKeyToDigit(key)
        if (digit != null) {
            onDigitPress(digit)
            return true
        }
        if (key == Key.Backspace || key == Key.Delete) {
            onBackspace()
            return true
        }
    }
    return false
}

@Composable
private fun resolvePinDialogCopy(state: PinModalState): Triple<String, String, Int> {
    val titleRes = when (state.step) {
        PinStep.SETUP_NEW -> R.string.pin_setup_title
        PinStep.CONFIRM_NEW -> R.string.pin_confirm_title
        PinStep.ENTER_CURRENT -> R.string.pin_verify_title
    }
    val titleText = when {
        state.action == PinAction.REMOTE_RESET_PIN && state.step == PinStep.SETUP_NEW -> "Đặt lại mã PIN 8 số cho TV"
        state.action == PinAction.REMOTE_RESET_PIN && state.step == PinStep.CONFIRM_NEW -> "Xác nhận mã PIN mới cho TV"
        state.action == PinAction.REMOTE_VERIFY_PIN -> "Kiểm tra mã PIN 8 số trên TV"
        state.action == PinAction.REMOTE_DISABLE_PIN_REQUIREMENT -> "Tắt yêu cầu PIN trên Điện thoại"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.REMOTE_SWITCH_FAMILY -> "Nhập PIN → Mở Chế độ Gia đình"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.REMOTE_SWITCH_KIDS -> "Nhập PIN → Chế độ Trẻ em"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.REMOTE_GRANT_1H -> "Nhập PIN → Cấp thêm phiên mới"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.REMOTE_WAKE_TV -> "Xác nhận PIN để Mở lại TV"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.VERIFY_WAKE_LOCAL_TV -> "Nhập PIN để Mở lại màn hình TV"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.VERIFY_ENABLE_UNINSTALL_LOCK -> "Nhập PIN → Bật khóa chống gỡ"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.VERIFY_DISABLE_UNINSTALL_LOCK -> "Nhập PIN → Tắt khóa chống gỡ"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.VERIFY_UNINSTALL_APP -> "Xác nhận mật khẩu để Gỡ ứng dụng"
        state.step == PinStep.ENTER_CURRENT && state.action == PinAction.VERIFY_UNINSTALL_ADMIN_GUARD -> "Chống gỡ bảo vệ • Nhập PIN 8 số"
        else -> stringResource(titleRes)
    }
    val subtitleRes = when (state.step) {
        PinStep.SETUP_NEW, PinStep.CONFIRM_NEW -> R.string.pin_setup_subtitle
        PinStep.ENTER_CURRENT -> R.string.pin_verify_subtitle
    }
    val subtitleText = when (state.action) {
        PinAction.REMOTE_RESET_PIN -> "Nhập 8 chữ số mới để cập nhật trực tiếp xuống Xiaomi Google TV đã ghép nối."
        PinAction.REMOTE_VERIFY_PIN -> "Nhập mã PIN 8 số để đối chiếu trực tiếp với Xiaomi Google TV xem có khớp không."
        PinAction.REMOTE_DISABLE_PIN_REQUIREMENT -> "Nhập mã PIN 8 số của TV để cho phép Điện thoại đổi chế độ 1 chạm."
        PinAction.REMOTE_SWITCH_FAMILY, PinAction.REMOTE_SWITCH_KIDS, PinAction.REMOTE_GRANT_1H ->
            "Nhập đúng mã PIN 8 số đang lưu trên Xiaomi Google TV để chuyển chế độ ngay từ Điện thoại."
        PinAction.VERIFY_ENABLE_UNINSTALL_LOCK -> "Dùng chung mã PIN 8 số chuyển chế độ để bật khóa chống gỡ ứng dụng trên TV."
        PinAction.VERIFY_DISABLE_UNINSTALL_LOCK -> "Nhập mã PIN 8 số chuyển chế độ để tắt bảo vệ chống gỡ ứng dụng trên TV."
        PinAction.VERIFY_UNINSTALL_APP -> "Nhập đúng mã PIN 8 số chuyển chế độ để tắt quyền bảo vệ và mở xác nhận gỡ KidShield TV 2.0."
        PinAction.VERIFY_UNINSTALL_ADMIN_GUARD -> "Phát hiện yêu cầu tắt quyền Quản trị thiết bị. Nhập mã PIN 8 số chuyển chế độ để xác nhận quyền Phụ huynh."
        else -> stringResource(subtitleRes)
    }
    return Triple(titleText, subtitleText, titleRes)
}
