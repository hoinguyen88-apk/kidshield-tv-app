package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.DeviceRole
import com.example.data.model.GuardState
import com.example.data.model.LockReason
import com.example.data.model.WatchMode
import com.example.service.TvLockOverlayController
import com.example.service.TvPowerController
import com.example.service.WatchGuardForegroundService
import com.example.ui.MainViewModel
import com.example.ui.PinAction
import com.example.ui.components.EncryptedPinDialog
import com.example.ui.components.formatMinutesSeconds
import com.example.ui.components.tvFocusHighlight
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.PhoneRemoteScreen
import com.example.ui.screens.ReportsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KidShieldTheme
import com.example.ui.theme.LocalKidShieldColors

sealed class AppDestination(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    data object Dashboard : AppDestination(
        route = "dashboard",
        labelRes = R.string.nav_home,
        selectedIcon = Icons.Filled.Home,
        unselectedIcon = Icons.Outlined.Home
    )

    data object Remote : AppDestination(
        route = "remote",
        labelRes = R.string.nav_remote,
        selectedIcon = Icons.Filled.PhoneAndroid,
        unselectedIcon = Icons.Outlined.PhoneAndroid
    )

    data object Reports : AppDestination(
        route = "reports",
        labelRes = R.string.nav_reports,
        selectedIcon = Icons.Filled.BarChart,
        unselectedIcon = Icons.Outlined.BarChart
    )

    data object Settings : AppDestination(
        route = "settings",
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
}

class MainActivity : ComponentActivity() {

    private var activeViewModel: MainViewModel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WatchGuardForegroundService.ensureRunning(this)

        setContent {
            val vm: MainViewModel = viewModel()
            activeViewModel = vm
            LaunchedEffect(Unit) {
                handlePinUnlockIntent(intent)
            }
            KidShieldTheme(darkTheme = true) {
                KidShieldRootApp(viewModel = vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handlePinUnlockIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        WatchGuardForegroundService.ensureRunning(this)
        WatchGuardForegroundService.syncOverlayImmediately(this)
        activeViewModel?.refreshVpnPermission()
        activeViewModel?.refreshDeviceAdmin()
        activeViewModel?.refreshOverlayPermission()
        activeViewModel?.refreshBatteryOptimization()
        activeViewModel?.triggerImmediateTick()
        handlePinUnlockIntent(intent)
    }

    override fun onPause() {
        isForeground = false
        WatchGuardForegroundService.syncOverlayImmediately(this)
        super.onPause()
    }

    private fun handlePinUnlockIntent(targetIntent: Intent?) {
        if (targetIntent?.getBooleanExtra(EXTRA_OPEN_PIN_UNLOCK, false) == true) {
            targetIntent.removeExtra(EXTRA_OPEN_PIN_UNLOCK)
            val vm = activeViewModel ?: return
            val state = vm.guardState.value
            val action = if (state.isTvStandbyBlackout) {
                PinAction.VERIFY_WAKE_LOCAL_TV
            } else {
                PinAction.VERIFY_TO_FAMILY
            }
            vm.requestPinAction(action)
        } else if (targetIntent?.getBooleanExtra(EXTRA_OPEN_UNINSTALL_GUARD_PIN, false) == true) {
            targetIntent.removeExtra(EXTRA_OPEN_UNINSTALL_GUARD_PIN)
            val vm = activeViewModel ?: return
            vm.requestPinAction(PinAction.VERIFY_UNINSTALL_ADMIN_GUARD)
        }
    }

    companion object {
        @Volatile
        var isForeground: Boolean = false
        const val EXTRA_OPEN_PIN_UNLOCK = "extra_open_pin_unlock"
        const val EXTRA_OPEN_UNINSTALL_GUARD_PIN = "extra_open_uninstall_guard_pin"
    }
}

@Composable
private fun KidShieldRootApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val guardState by viewModel.guardState.collectAsStateWithLifecycle()
    val weeklyReport by viewModel.weeklyReport.collectAsStateWithLifecycle()
    val pinModalState by viewModel.pinModalState.collectAsStateWithLifecycle()
    val selectedDayIndex by viewModel.selectedDayIndex.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.statusBannerMessage.collectAsStateWithLifecycle()
    val phoneRemoteState by viewModel.phoneRemoteState.collectAsStateWithLifecycle()
    val requestDeviceAdminEnable by viewModel.requestDeviceAdminEnable.collectAsStateWithLifecycle()
    val launchSystemUninstall by viewModel.launchSystemUninstall.collectAsStateWithLifecycle()

    val isParentRemote = guardState.deviceRole == DeviceRole.PARENT_REMOTE
    val destinations = remember(isParentRemote) {
        if (isParentRemote) {
            listOf(AppDestination.Remote, AppDestination.Settings)
        } else {
            listOf(
                AppDestination.Dashboard,
                AppDestination.Remote,
                AppDestination.Reports,
                AppDestination.Settings
            )
        }
    }
    val initialStartDestination = remember {
        if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) {
            AppDestination.Remote.route
        } else {
            AppDestination.Dashboard.route
        }
    }

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: initialStartDestination

    LaunchedEffect(guardState.deviceRole) {
        if (guardState.deviceRole == DeviceRole.PARENT_REMOTE) {
            if (currentRoute !in listOf(AppDestination.Remote.route, AppDestination.Settings.route)) {
                navController.navigate(AppDestination.Remote.route) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshVpnPermission()
        viewModel.triggerImmediateTick()
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshOverlayPermission()
        viewModel.triggerImmediateTick()
    }

    val deviceAdminLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshDeviceAdmin()
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    LaunchedEffect(bannerMessage) {
        bannerMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusBanner()
        }
    }

    val openAppBatterySettings: () -> Unit = {
        val appDetailsIntent = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:${context.packageName}")
        )
        val opened = runCatching {
            if (appDetailsIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(appDetailsIntent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!opened) {
            viewModel.showBannerMessage(
                "Hãy vào Cài đặt TV -> Ứng dụng -> KidShield TV -> Pin/Tiết kiệm pin -> chọn Không tối ưu hóa để giữ khóa chạy nền ổn định."
            )
        }
    }

    val requestVpnSetup: () -> Unit = {
        val intent = VpnService.prepare(context)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            viewModel.refreshVpnPermission()
            viewModel.triggerImmediateTick()
        }
    }

    val requestOverlaySetup: () -> Unit = {
        val primaryIntent = TvLockOverlayController.buildOverlayPermissionIntent(context)
        val launched = runCatching {
            if (primaryIntent.resolveActivity(context.packageManager) != null) {
                overlayPermissionLauncher.launch(primaryIntent)
                true
            } else {
                false
            }
        }.getOrDefault(false)

        if (!launched) {
            val genericOverlayIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
            } else {
                Intent(android.provider.Settings.ACTION_SETTINGS)
            }
            val fallbackLaunched = runCatching {
                if (genericOverlayIntent.resolveActivity(context.packageManager) != null) {
                    overlayPermissionLauncher.launch(genericOverlayIntent)
                    true
                } else {
                    false
                }
            }.getOrDefault(false)

            if (!fallbackLaunched) {
                val appDetailsIntent = Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:${context.packageName}")
                )
                val detailsLaunched = runCatching {
                    if (appDetailsIntent.resolveActivity(context.packageManager) != null) {
                        overlayPermissionLauncher.launch(appDetailsIntent)
                        true
                    } else {
                        false
                    }
                }.getOrDefault(false)

                if (!detailsLaunched) {
                    viewModel.showBannerMessage(
                        "Hãy vào Cài đặt TV -> Ứng dụng -> Quyền truy cập đặc biệt -> Hiển thị trên ứng dụng khác và bật cho KidShield TV."
                    )
                }
            }
        }
    }

    val requestDeviceAdminSetup: () -> Unit = {
        val intent = TvPowerController.buildEnableDeviceAdminIntent(context)
        val launched = runCatching {
            if (intent.resolveActivity(context.packageManager) != null) {
                deviceAdminLauncher.launch(intent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!launched) {
            viewModel.showBannerMessage(
                "Thiết bị này hạn chế màn hình Quản trị thiết bị hệ thống — app vẫn bảo vệ bằng khóa PIN 8 số trong Cài đặt."
            )
        }
    }

    LaunchedEffect(requestDeviceAdminEnable) {
        if (requestDeviceAdminEnable) {
            viewModel.consumeDeviceAdminEnableRequest()
            requestDeviceAdminSetup()
        }
    }

    LaunchedEffect(launchSystemUninstall) {
        if (launchSystemUninstall) {
            viewModel.consumeSystemUninstallLaunch()
            val uninstallIntent = TvPowerController.buildUninstallAppIntent(context)
            val launched = runCatching {
                context.startActivity(uninstallIntent)
                true
            }.getOrDefault(false)
            if (!launched) {
                openAppBatterySettings()
            }
        }
    }

    val navigateTo: (AppDestination) -> Unit = { dest ->
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 680.dp || guardState.isTvDevice

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTo(dest) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier
                                    .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                                    .testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        Spacer(modifier = Modifier.weight(1f))
                        destinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTo(dest) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = stringResource(dest.labelRes)
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier
                                    .tvFocusHighlight(shape = RoundedCornerShape(14.dp))
                                    .testTag("rail_${dest.route}")
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = initialStartDestination,
                        modifier = Modifier.widthIn(max = 1120.dp)
                    ) {
                        composable(AppDestination.Dashboard.route) {
                            DashboardScreen(
                                guardState = guardState,
                                onRequestVpnPermission = requestVpnSetup,
                                onRequestOverlayPermission = requestOverlaySetup,
                                onRequestSetupPin = {
                                    viewModel.requestPinAction(PinAction.SETUP_INITIAL)
                                },
                                onRequestFamilyMode = {
                                    viewModel.requestPinAction(PinAction.VERIFY_TO_FAMILY)
                                },
                                onSwitchToKidsMode = {
                                    viewModel.switchToKidsMode()
                                },
                                onRequestGrantExtraHour = {
                                    viewModel.requestPinAction(PinAction.VERIFY_GRANT_HOUR)
                                },
                                onTogglePause = {
                                    viewModel.togglePaused()
                                },
                                onRegeneratePairingCode = viewModel::regeneratePairingCode,
                                onRequestDeviceAdmin = requestDeviceAdminSetup,
                                onOpenAppBatterySettings = openAppBatterySettings,
                                onOpenPhoneRemote = {
                                    navigateTo(AppDestination.Remote)
                                }
                            )
                        }

                        composable(AppDestination.Remote.route) {
                            PhoneRemoteScreen(
                                guardState = guardState,
                                remoteState = phoneRemoteState,
                                onStartDiscovery = { force -> viewModel.startLanTvDiscovery(force) },
                                onStopDiscovery = viewModel::stopLanTvDiscovery,
                                onHostChange = viewModel::updateManualHost,
                                onPortChange = viewModel::updateManualPort,
                                onPairingCodeChange = viewModel::updatePairingCodeInput,
                                onConnectByPairingCode = viewModel::connectWithPairingCode,
                                onQrScanned = viewModel::connectFromQrText,
                                onCameraPermissionDenied = {
                                    viewModel.setRemoteConnectionError(
                                        "Cần cấp quyền Camera để quét mã QR, hoặc bạn có thể nhập mã 6 số trực tiếp ở trên."
                                    )
                                },
                                onConnect = viewModel::connectToTv,
                                onDisconnect = viewModel::disconnectRemoteTv,
                                onRemoteSwitchFamily = {
                                    viewModel.requestPinAction(PinAction.REMOTE_SWITCH_FAMILY)
                                },
                                onRemoteSwitchKids = {
                                    viewModel.requestPinAction(PinAction.REMOTE_SWITCH_KIDS)
                                },
                                onRemoteGrantHour = {
                                    viewModel.requestPinAction(PinAction.REMOTE_GRANT_1H)
                                },
                                onRemoteFetchReport = {
                                    viewModel.requestPinAction(PinAction.REMOTE_FETCH_REPORT)
                                },
                                onRemotePowerOffTv = viewModel::powerOffRemoteTvDirectly,
                                onRemoteWakeTv = {
                                    viewModel.requestPinAction(PinAction.REMOTE_WAKE_TV)
                                },
                                onRemoteResetPin = {
                                    viewModel.requestPinAction(PinAction.REMOTE_RESET_PIN)
                                },
                                onRemoteUnlockFamilyWithPin = {
                                    viewModel.requestPinAction(PinAction.REMOTE_SWITCH_FAMILY, forcePinPrompt = true)
                                },
                                onRemoteGrantHourWithPin = {
                                    viewModel.requestPinAction(PinAction.REMOTE_GRANT_1H, forcePinPrompt = true)
                                },
                                onRemoteVerifyPin = {
                                    viewModel.requestPinAction(PinAction.REMOTE_VERIFY_PIN, forcePinPrompt = true)
                                },
                                onToggleRemoteRequirePin = viewModel::setRemoteRequirePinForPairedPhone
                            )
                        }

                        composable(AppDestination.Reports.route) {
                            ReportsScreen(
                                guardState = guardState,
                                weeklyReport = weeklyReport,
                                selectedDayIndex = selectedDayIndex,
                                onSelectDay = viewModel::selectReportDay,
                                onUnlockParent = {
                                    viewModel.requestPinAction(PinAction.VERIFY_OPEN_REPORTS)
                                }
                            )
                        }

                        composable(AppDestination.Settings.route) {
                            SettingsScreen(
                                guardState = guardState,
                                onUnlockParent = {
                                    viewModel.requestPinAction(PinAction.VERIFY_OPEN_SETTINGS)
                                },
                                onRequestVpnPermission = requestVpnSetup,
                                onRequestOverlayPermission = requestOverlaySetup,
                                onSelectDeviceRole = viewModel::setDeviceRole,
                                onUpdateWatchAndBreakMinutes = viewModel::setWatchAndBreakMinutes,
                                onToggleAutoSleepOnLockout = viewModel::setAutoSleepOnLockout,
                                onToggleRequirePinForPairedPhone = viewModel::setRequirePinForPairedPhone,
                                onToggleShuffledKeypad = viewModel::setShuffledKeypadEnabled,
                                onToggleLockToKidsOnBoot = viewModel::setLockToKidsOnBoot,
                                onToggleTvServer = viewModel::setTvServerEnabled,
                                onGrantNewKidsHour = {
                                    viewModel.requestPinAction(PinAction.VERIFY_GRANT_HOUR)
                                },
                                onChangePin = {
                                    viewModel.requestPinAction(PinAction.VERIFY_CHANGE_PIN)
                                },
                                onLockParentPanel = viewModel::lockParentPanel,
                                onRequestDeviceAdmin = requestDeviceAdminSetup,
                                onOpenAppBatterySettings = openAppBatterySettings,
                                onUpdateParentOwnerName = viewModel::setParentOwnerName,
                                onToggleUninstallProtection = viewModel::requestToggleUninstallProtection,
                                onRequestPinUninstall = viewModel::requestPinVerifiedUninstall
                            )
                        }
                    }
                }
            }
        }

        if (guardState.isTvDevice && guardState.deviceRole == DeviceRole.TV_GUARD && guardState.isTvStandbyBlackout) {
            TvStandbyBlackoutOverlay(
                parentOwnerName = guardState.parentOwnerName,
                isOverlayPermissionGranted = guardState.isOverlayPermissionGranted,
                onUnlockWithPin = {
                    viewModel.requestPinAction(PinAction.VERIFY_WAKE_LOCAL_TV)
                },
                onOpenParentSettings = {
                    viewModel.requestPinAction(PinAction.VERIFY_OPEN_SETTINGS)
                }
            )
        } else if (
            guardState.isTvDevice &&
            guardState.deviceRole == DeviceRole.TV_GUARD &&
            guardState.activeMode == WatchMode.KIDS &&
            guardState.isKidsLockedOut &&
            !guardState.isParentUnlockedInApp
        ) {
            TvKidsLockoutOverlay(
                guardState = guardState,
                onUnlockToFamily = {
                    viewModel.requestPinAction(PinAction.VERIFY_TO_FAMILY)
                },
                onOpenParentSettings = {
                    viewModel.requestPinAction(PinAction.VERIFY_OPEN_SETTINGS)
                }
            )
        }

        EncryptedPinDialog(
            state = pinModalState,
            shuffledKeypadEnabled = guardState.shuffledKeypadEnabled,
            cooldownSeconds = guardState.pinCooldownRemainingSeconds,
            isTvDevice = guardState.isTvDevice,
            onDigitPress = viewModel::onPinDigitPressed,
            onBackspace = viewModel::onPinBackspace,
            onClear = viewModel::onPinClear,
            onRetrySubmit = viewModel::retryRemotePinSubmit,
            onDismiss = viewModel::dismissPinModal
        )
    }
}

@Composable
private fun TvStandbyBlackoutOverlay(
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
            androidx.compose.material3.Surface(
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
            androidx.compose.material3.Surface(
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
            androidx.compose.material3.Button(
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
                text = "KidShield TV • Phiên bản v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun TvKidsLockoutOverlay(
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

            androidx.compose.material3.Surface(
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

            androidx.compose.material3.Surface(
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

            androidx.compose.material3.Button(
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
                text = "KidShield TV • Phiên bản v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFF64748B),
                textAlign = TextAlign.Center
            )
        }
    }
}
