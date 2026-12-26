package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.model.GuardState
import com.example.ui.components.TvPairingQrDialog

@Composable
fun DashboardScreen(
    guardState: GuardState,
    onRequestVpnPermission: () -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onRequestSetupPin: () -> Unit,
    onRequestFamilyMode: () -> Unit,
    onSwitchToKidsMode: () -> Unit,
    onRequestGrantExtraHour: () -> Unit,
    onTogglePause: () -> Unit,
    onRegeneratePairingCode: () -> Unit = {},
    onRequestDeviceAdmin: () -> Unit = {},
    onOpenAppBatterySettings: () -> Unit = {},
    onOpenPhoneRemote: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showPairingQrDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        val isWide = maxWidth >= 680.dp

        if (isWide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    HeroModeBannerCard(guardState = guardState)
                    ModeSelectorSwitchBar(
                        guardState = guardState,
                        onSelectKids = onSwitchToKidsMode,
                        onSelectFamily = onRequestFamilyMode
                    )
                    TimerRingCard(guardState = guardState)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    SetupAndVpnAlerts(
                        guardState = guardState,
                        onRequestSetupPin = onRequestSetupPin,
                        onRequestVpnPermission = onRequestVpnPermission,
                        onRequestOverlayPermission = onRequestOverlayPermission,
                        onRequestDeviceAdmin = onRequestDeviceAdmin,
                        onOpenAppBatterySettings = onOpenAppBatterySettings,
                        onOpenPhoneRemote = onOpenPhoneRemote
                    )
                    LockoutWarningCard(guardState = guardState)
                    CurfewAndShieldCard(guardState = guardState)
                    TvLanPairingInfoCard(
                        guardState = guardState,
                        onOpenQrDialog = { showPairingQrDialog = true }
                    )
                    ActionControlsCard(
                        guardState = guardState,
                        onRequestFamilyMode = onRequestFamilyMode,
                        onSwitchToKidsMode = onSwitchToKidsMode,
                        onRequestGrantExtraHour = onRequestGrantExtraHour,
                        onTogglePause = onTogglePause
                    )
                    DashboardVersionFooter(ownerName = guardState.parentOwnerName)
                }
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HeroModeBannerCard(guardState = guardState)
                ModeSelectorSwitchBar(
                    guardState = guardState,
                    onSelectKids = onSwitchToKidsMode,
                    onSelectFamily = onRequestFamilyMode
                )
                SetupAndVpnAlerts(
                    guardState = guardState,
                    onRequestSetupPin = onRequestSetupPin,
                    onRequestVpnPermission = onRequestVpnPermission,
                    onRequestOverlayPermission = onRequestOverlayPermission,
                    onRequestDeviceAdmin = onRequestDeviceAdmin,
                    onOpenAppBatterySettings = onOpenAppBatterySettings,
                    onOpenPhoneRemote = onOpenPhoneRemote
                )
                TimerRingCard(guardState = guardState)
                LockoutWarningCard(guardState = guardState)
                CurfewAndShieldCard(guardState = guardState)
                TvLanPairingInfoCard(
                    guardState = guardState,
                    onOpenQrDialog = { showPairingQrDialog = true }
                )
                ActionControlsCard(
                    guardState = guardState,
                    onRequestFamilyMode = onRequestFamilyMode,
                    onSwitchToKidsMode = onSwitchToKidsMode,
                    onRequestGrantExtraHour = onRequestGrantExtraHour,
                    onTogglePause = onTogglePause
                )
                DashboardVersionFooter(ownerName = guardState.parentOwnerName)
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (showPairingQrDialog) {
        TvPairingQrDialog(
            guardState = guardState,
            onRegenerateCode = onRegeneratePairingCode,
            onDismiss = { showPairingQrDialog = false }
        )
    }
}
