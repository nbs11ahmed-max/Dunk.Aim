package com.example.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.physics.DetectionEngineMode
import com.example.ui.screens.CalibrationLabScreen
import com.example.ui.screens.CoachChatScreen
import com.example.ui.screens.ControlHubScreen
import com.example.ui.screens.ScreenshotAnalyzerScreen
import com.example.ui.theme.CourtSurface
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.MidnightCourt
import com.example.ui.theme.NeonOrange

enum class DunkGuideTab(
    val titleRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    CONTROL(R.string.tab_control, Icons.Filled.Radar, Icons.Outlined.Radar),
    COACH_CHAT(R.string.tab_coach_chat, Icons.Filled.Forum, Icons.Outlined.Forum),
    CALIBRATION(R.string.tab_calibration, Icons.Filled.Tune, Icons.Outlined.Tune),
    ANALYZER(R.string.tab_analyzer, Icons.Filled.PhotoLibrary, Icons.Outlined.PhotoLibrary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DunkGuideApp(
    viewModel: MainViewModel,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    needsNotificationPermission: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onTriggerQuickScan: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val learnedProfile by viewModel.learnedProfile.collectAsStateWithLifecycle()
    val runtimeState by viewModel.runtimeState.collectAsStateWithLifecycle()
    val isAutoThrowReady by viewModel.isAutoThrowReady.collectAsStateWithLifecycle()
    val screenshotState by viewModel.screenshotState.collectAsStateWithLifecycle()
    val videoLearningState by viewModel.videoLearningState.collectAsStateWithLifecycle()
    val coachChatState by viewModel.coachChatState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(DunkGuideTab.CONTROL) }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 680.dp

            Scaffold(
                containerColor = MidnightCourt,
                contentWindowInsets = WindowInsets.safeDrawing,
                topBar = {
                    CenterAlignedTopAppBar(
                        title = {
                            Text(
                                text = stringResource(currentTab.titleRes),
                                style = MaterialTheme.typography.titleLarge
                            )
                        },
                        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                            containerColor = MidnightCourt,
                            titleContentColor = MaterialTheme.colorScheme.onBackground
                        )
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar(
                            containerColor = CourtSurface
                        ) {
                            DunkGuideTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.titleRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.titleRes)) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = NeonOrange,
                                        selectedTextColor = NeonOrange,
                                        indicatorColor = NeonOrange.copy(alpha = 0.16f),
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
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
                    if (useRail) {
                        NavigationRail(containerColor = CourtSurface) {
                            DunkGuideTab.entries.forEach { tab ->
                                val selected = currentTab == tab
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = stringResource(tab.titleRes)
                                        )
                                    },
                                    label = { Text(stringResource(tab.titleRes)) }
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        when (currentTab) {
                            DunkGuideTab.CONTROL -> ControlHubScreen(
                                hasOverlayPermission = hasOverlayPermission,
                                hasNotificationPermission = hasNotificationPermission,
                                needsNotificationPermission = needsNotificationPermission,
                                isAutoThrowReady = isAutoThrowReady,
                                runtimeState = runtimeState,
                                settings = settings,
                                learnedProfile = learnedProfile,
                                videoLearningState = videoLearningState,
                                onRequestOverlayPermission = onRequestOverlayPermission,
                                onRequestNotificationPermission = onRequestNotificationPermission,
                                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                                onStartOverlay = onStartOverlay,
                                onStopOverlay = onStopOverlay,
                                onTriggerQuickScan = onTriggerQuickScan,
                                onToggleAutoScan = viewModel::updateAutoScanEnabled,
                                onAutoScanMaxCountChange = viewModel::updateAutoScanMaxCount,
                                onToggleAutoThrow = viewModel::updateAutoThrowEnabled,
                                onToggleLearningMode = viewModel::updateLearningModeEnabled,
                                onToggleLearningLocked = viewModel::updateLearningLocked,
                                onVideoPickedForLearning = viewModel::analyzeGameplayVideo,
                                onToggleOfflineBeast = { offline ->
                                    viewModel.updateDetectionEngineMode(
                                        if (offline) DetectionEngineMode.SHAPE_ONLY else DetectionEngineMode.HYBRID
                                    )
                                },
                                onFreestyleModeChange = viewModel::updateFreestyleMode,
                                onOpenCoachChat = { currentTab = DunkGuideTab.COACH_CHAT }
                            )

                            DunkGuideTab.COACH_CHAT -> CoachChatScreen(
                                chatState = coachChatState,
                                learnedProfile = learnedProfile,
                                onSendMessage = viewModel::sendCoachingMessage,
                                onAddManualRule = viewModel::addManualTacticalRule,
                                onToggleLearningLocked = viewModel::updateLearningLocked,
                                onRemoveRule = viewModel::removeTacticalRule,
                                onClearChat = viewModel::clearCoachingChat,
                                onBackToHome = { currentTab = DunkGuideTab.CONTROL }
                            )

                            DunkGuideTab.CALIBRATION -> CalibrationLabScreen(
                                settings = settings,
                                learnedProfile = learnedProfile,
                                onGravityChange = viewModel::updateGravityScale,
                                onPullBackChange = viewModel::updatePullBackMultiplier,
                                onThrowPowerChange = viewModel::updateThrowPowerScale,
                                onOpacityChange = viewModel::updateLineOpacity,
                                onStrokeWidthChange = viewModel::updateStrokeWidth,
                                onColorChange = viewModel::updateColor,
                                onIntervalChange = viewModel::updateAutoScanInterval,
                                onDetectionModeChange = viewModel::updateDetectionEngineMode,
                                onFreestyleModeChange = viewModel::updateFreestyleMode,
                                onShowPullBackChange = viewModel::updateShowPullBackGuide,
                                onShowReticleChange = viewModel::updateShowLandingReticle,
                                onPreferBankChange = viewModel::updatePreferBankOnBlockedHoop,
                                onToggleLearningLocked = viewModel::updateLearningLocked,
                                onRemoveRule = viewModel::removeTacticalRule,
                                onResetLearnedProfile = viewModel::resetLearnedProfile,
                                onResetDefaults = viewModel::resetDefaults,
                                onBackToHome = { currentTab = DunkGuideTab.CONTROL }
                            )

                            DunkGuideTab.ANALYZER -> ScreenshotAnalyzerScreen(
                                uiState = screenshotState,
                                settings = settings,
                                onImagePicked = viewModel::analyzeSelectedScreenshot,
                                onApplyToOverlay = { detection, durationMs ->
                                    viewModel.applyScreenshotResultToOverlay(detection, durationMs)
                                    currentTab = DunkGuideTab.CONTROL
                                },
                                onBackToHome = { currentTab = DunkGuideTab.CONTROL }
                            )
                        }
                    }
                }
            }
        }
    }
}
