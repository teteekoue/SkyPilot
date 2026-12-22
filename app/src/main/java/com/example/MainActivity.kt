package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Mouse
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.db.AgentSessionEntity
import com.example.data.db.ModelProfileEntity
import com.example.ui.components.ModelPickerSheet
import com.example.ui.components.ProfileEditorSheet
import com.example.ui.components.SessionDetailSheet
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.PilotScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SkyPilotTheme
import com.example.ui.viewmodel.HarnessRoleKind
import com.example.ui.viewmodel.SkyPilotViewModel

private enum class AppTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String,
) {
    PILOT(R.string.nav_pilot, Icons.Filled.Mouse, Icons.Outlined.Mouse, "nav_pilot"),
    MODELS(R.string.nav_models, Icons.Filled.Hub, Icons.Outlined.Hub, "nav_models"),
    HISTORY(R.string.nav_history, Icons.Filled.History, Icons.Outlined.History, "nav_history"),
    SETTINGS(R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings"),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: SkyPilotViewModel = viewModel()
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            SkyPilotTheme(themeMode = settings.themeMode) {
                SkyPilotRoot(
                    viewModel = viewModel,
                    onMinimizeApp = { moveTaskToBack(true) },
                )
            }
        }
    }
}

@Composable
private fun SkyPilotRoot(
    viewModel: SkyPilotViewModel,
    onMinimizeApp: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val profiles by viewModel.profiles.collectAsStateWithLifecycle()
    val activeProfile by viewModel.activeProfile.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val runtime by viewModel.runtimeState.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val modelFeedback by viewModel.modelFeedback.collectAsStateWithLifecycle()
    val rolePickerState by viewModel.rolePickerState.collectAsStateWithLifecycle()
    val historyFilter by viewModel.historyFilter.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(AppTab.PILOT) }
    var showProfileEditor by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<ModelProfileEntity?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    var pickedModelOverride by remember { mutableStateOf<String?>(null) }
    var selectedSession by remember { mutableStateOf<AgentSessionEntity?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(bannerMessage) {
        val msg = bannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearBanner()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 700.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        modifier = Modifier.navigationBarsPadding(),
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.tag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.tag),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.weight(1f).fillMaxSize(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                        when (currentTab) {
                            AppTab.PILOT -> PilotScreen(
                                runtime = runtime,
                                activeProfile = activeProfile,
                                hasOverlayPermission = permissions.overlayGranted,
                                hasAccessibilityPermission = permissions.accessibilityEnabled || runtime.isAccessibilityConnected,
                                hasMicPermission = permissions.micGranted,
                                memoryCount = memories.size,
                                onStartOverlay = { viewModel.startOverlayMenu(onMinimizeApp) },
                                onStopOverlay = viewModel::stopOverlayMenu,
                                onStopAgent = viewModel::stopAgent,
                                onTogglePause = viewModel::togglePauseAgent,
                                onDemoCursor = viewModel::runCursorDemo,
                                onOpenModels = { currentTab = AppTab.MODELS },
                                onOpenPermissions = { currentTab = AppTab.SETTINGS },
                            )

                            AppTab.MODELS -> ModelsScreen(
                                profiles = profiles,
                                activeProfile = activeProfile,
                                settings = settings,
                                hasKeyForProfile = viewModel::hasApiKey,
                                maskKeyForProfile = viewModel::maskApiKey,
                                isSecretKeyForProfile = viewModel::isUsingSecretKey,
                                onAddProfile = {
                                    viewModel.clearModelFeedback()
                                    editingProfile = null
                                    pickedModelOverride = null
                                    showProfileEditor = true
                                },
                                onEditProfile = { profile ->
                                    viewModel.clearModelFeedback()
                                    editingProfile = profile
                                    pickedModelOverride = null
                                    showProfileEditor = true
                                },
                                onSetActive = viewModel::setActiveProfile,
                                onDeleteProfile = viewModel::deleteProfile,
                                onQuickTest = { profile ->
                                    viewModel.testConnection(profile.id, profile.baseUrl, null)
                                    viewModel.showMessage("Test de connexion vers ${profile.name} lancé…")
                                    editingProfile = profile
                                    pickedModelOverride = null
                                    showProfileEditor = true
                                },
                                onToggleHarness = viewModel::setHarnessEnabled,
                                onSelectRoleProvider = { role, profile ->
                                    when (role) {
                                        HarnessRoleKind.PLANNER -> viewModel.setPlannerRole(profile.id, profile.selectedModel)
                                        HarnessRoleKind.DECISION -> viewModel.setDecisionRole(profile.id, profile.selectedModel)
                                        HarnessRoleKind.VOICE -> {
                                            val defaultStt = if (profile.presetId == "groq") "whisper-large-v3-turbo" else "Android local"
                                            viewModel.setVoiceRole(profile.id, defaultStt)
                                        }
                                    }
                                },
                                onPickRoleModel = { role, profile ->
                                    viewModel.openRoleModelPicker(role, profile)
                                },
                                onToggleVoiceTts = viewModel::setVoiceTtsEnabled,
                            )

                            AppTab.HISTORY -> HistoryScreen(
                                sessions = sessions,
                                memories = memories,
                                activeFilter = historyFilter,
                                onFilterChange = viewModel::setHistoryFilter,
                                onOpenSession = { selectedSession = it },
                                onClearAll = viewModel::clearAllHistory,
                                onAddMemoryFact = viewModel::addMemoryFact,
                                onDeleteMemory = viewModel::deleteMemory,
                                onClearMemories = viewModel::clearAllMemories,
                            )

                            AppTab.SETTINGS -> SettingsScreen(
                                settings = settings,
                                memories = memories,
                                overlayGranted = permissions.overlayGranted,
                                accessibilityEnabled = permissions.accessibilityEnabled || runtime.isAccessibilityConnected,
                                accessibilityEnabledInSettings = permissions.accessibilityEnabledInSettings,
                                batteryUnrestricted = permissions.batteryUnrestricted,
                                micGranted = permissions.micGranted,
                                onOpenAccessibilitySettings = viewModel::openAccessibilitySettings,
                                onOpenOverlaySettings = viewModel::openOverlaySettings,
                                onOpenBatterySettings = viewModel::openBatteryOptimizationSettings,
                                onPermissionsChanged = viewModel::refreshPermissions,
                                onThemeModeChange = viewModel::setThemeMode,
                                onCursorColorChange = viewModel::setCursorColor,
                                onCursorScaleChange = viewModel::setCursorScale,
                                onCursorSpeedChange = viewModel::setCursorSpeedMs,
                                onShowLabelChange = viewModel::setShowCursorLabel,
                                onShowAnnotationsChange = viewModel::setShowAnnotations,
                                onRequireConfirmChange = viewModel::setRequireConfirmation,
                                onMaxStepsChange = viewModel::setMaxSteps,
                                onStepDelayChange = viewModel::setStepDelayMs,
                                onIncludeUiTreeChange = viewModel::setIncludeUiHierarchy,
                                onAutoMinimizeChange = viewModel::setAutoMinimizeOnLaunch,
                                onMemoryEnabledChange = viewModel::setMemoryEnabled,
                                onCalibrationGridChange = viewModel::setCalibrationGridEnabled,
                                onAddMemoryFact = viewModel::addMemoryFact,
                                onUpdateMemory = viewModel::updateMemory,
                                onDeleteMemory = viewModel::deleteMemory,
                                onClearMemories = viewModel::clearAllMemories,
                                onNotifyMessage = viewModel::showMessage,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showProfileEditor) {
        ProfileEditorSheet(
            editingProfile = editingProfile,
            initialApiKey = editingProfile?.let { viewModel.getLocalApiKey(it.id) } ?: "",
            hasSecretFallback = editingProfile?.let { viewModel.isUsingSecretKey(it.id) } ?: false,
            hasSecretKeyAvailable = editingProfile?.let { viewModel.hasSecretKey(it.id) } ?: false,
            maskedSecretKey = editingProfile?.let { viewModel.maskSecretKey(it.id) } ?: "",
            feedback = modelFeedback,
            selectedModelOverride = pickedModelOverride,
            onDismiss = {
                showProfileEditor = false
                editingProfile = null
                pickedModelOverride = null
            },
            onFetchModels = viewModel::fetchModels,
            onTestConnection = viewModel::testConnection,
            onOpenModelPicker = { showModelPicker = true },
            onSave = { existingId, presetId, name, baseUrl, selectedModel, supportsVision, temp, maxTok, addon, apiKey, makeActive ->
                viewModel.saveProfile(
                    existingId = existingId,
                    presetId = presetId,
                    name = name,
                    baseUrl = baseUrl,
                    selectedModel = selectedModel,
                    supportsVision = supportsVision,
                    temperature = temp,
                    maxTokens = maxTok,
                    systemPromptAddon = addon,
                    apiKeyInput = apiKey,
                    makeActive = makeActive,
                )
                showProfileEditor = false
                editingProfile = null
                pickedModelOverride = null
            },
        )
    }

    if (showModelPicker) {
        ModelPickerSheet(
            models = modelFeedback.fetchedModels,
            isLoading = modelFeedback.isFetchingModels,
            errorMessage = modelFeedback.fetchError,
            onSelect = { modelId ->
                pickedModelOverride = modelId
                showModelPicker = false
            },
            onDismiss = { showModelPicker = false },
        )
    }

    rolePickerState?.let { picker ->
        ModelPickerSheet(
            models = picker.models,
            isLoading = picker.isLoading,
            errorMessage = picker.errorMessage,
            onSelect = viewModel::applyPickedRoleModel,
            onDismiss = viewModel::dismissRolePicker,
        )
    }

    selectedSession?.let { session ->
        val stepsFlow = remember(session.id) { viewModel.observeSteps(session.id) }
        val steps by stepsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
        SessionDetailSheet(
            session = session,
            steps = steps,
            onReplay = { prompt ->
                selectedSession = null
                viewModel.replayTaskFromHistory(prompt, onMinimizeApp)
            },
            onDelete = { id ->
                viewModel.deleteSession(id)
                selectedSession = null
            },
            onDismiss = { selectedSession = null },
        )
    }
}
