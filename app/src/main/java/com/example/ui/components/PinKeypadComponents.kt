package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

@Composable
internal fun PinDigitButton(
    digit: Int,
    enabled: Boolean,
    stealthMode: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    var isFocused by remember { mutableStateOf(false) }
    var showBriefUnderline by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val currentOnClick by rememberUpdatedState(onClick)

    LaunchedEffect(isFocused, stealthMode, digit) {
        if (stealthMode && isFocused) {
            showBriefUnderline = true
            delay(1000L)
            showBriefUnderline = false
        } else {
            showBriefUnderline = false
        }
    }

    val underlineAlpha by animateFloatAsState(
        targetValue = if (stealthMode && showBriefUnderline && enabled) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "pinUnderlineAlpha"
    )

    val bgColor = if (enabled) {
        MaterialTheme.colorScheme.surfaceVariant
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    }
    val focusModifier = if (stealthMode) {
        Modifier
            .onFocusChanged { isFocused = it.isFocused }
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                shape = shape
            )
    } else {
        Modifier
            .tvFocusHighlight(shape = shape)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f), shape)
    }
    Box(
        modifier = modifier
            .size(width = 80.dp, height = 56.dp)
            .clip(shape)
            .background(bgColor)
            .then(focusModifier)
            .let { mod ->
                if (stealthMode) {
                    mod.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { currentOnClick() }
                    )
                } else {
                    mod.clickable(enabled = enabled, onClick = { currentOnClick() })
                }
            }
            .testTag("pin_key_$digit"),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = digit.toString(),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            color = if (enabled) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
            }
        )
        if (underlineAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .width(20.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f * underlineAlpha))
            )
        }
    }
}

@Composable
internal fun PinActionButton(
    onClick: () -> Unit,
    enabled: Boolean,
    stealthMode: Boolean,
    tag: String,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    var isFocused by remember { mutableStateOf(false) }
    var showBriefUnderline by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    LaunchedEffect(isFocused, stealthMode) {
        if (stealthMode && isFocused) {
            showBriefUnderline = true
            delay(1000L)
            showBriefUnderline = false
        } else {
            showBriefUnderline = false
        }
    }

    val underlineAlpha by animateFloatAsState(
        targetValue = if (stealthMode && showBriefUnderline) 1f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "pinActionUnderlineAlpha"
    )

    val focusModifier = if (stealthMode) {
        Modifier
            .onFocusChanged { isFocused = it.isFocused }
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                shape = shape
            )
    } else {
        Modifier.tvFocusHighlight(shape = shape)
    }

    Box(
        modifier = Modifier
            .size(width = 80.dp, height = 56.dp)
            .then(focusModifier)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (enabled) 0.7f else 0.35f))
            .let { mod ->
                if (stealthMode) {
                    mod.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    mod.clickable(enabled = enabled, onClick = onClick)
                }
            }
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        content()
        if (underlineAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .width(20.dp)
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f * underlineAlpha))
            )
        }
    }
}

internal fun mapKeyToDigit(key: Key): Int? {
    return when (key) {
        Key.Zero, Key.NumPad0 -> 0
        Key.One, Key.NumPad1 -> 1
        Key.Two, Key.NumPad2 -> 2
        Key.Three, Key.NumPad3 -> 3
        Key.Four, Key.NumPad4 -> 4
        Key.Five, Key.NumPad5 -> 5
        Key.Six, Key.NumPad6 -> 6
        Key.Seven, Key.NumPad7 -> 7
        Key.Eight, Key.NumPad8 -> 8
        Key.Nine, Key.NumPad9 -> 9
        else -> null
    }
}
