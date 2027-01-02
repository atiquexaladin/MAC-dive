package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.service.FloatingOrbService
import com.example.ui.MacDiveTab
import com.example.ui.MainViewModel
import com.example.ui.components.MacDiveFloatingNavBar
import com.example.ui.components.MacDiveNavigationRail
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.ModelsScreen
import com.example.ui.screens.PrivacyScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.TasksScreen
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.MacDiveTheme
import com.example.ui.theme.ObsidianBg

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIntentTriggers(intent)

        setContent {
            MacDiveTheme {
                MacDiveApp(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentTriggers(intent)
    }

    private fun handleIntentTriggers(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(FloatingOrbService.EXTRA_START_VOICE, false)) {
            intent.removeExtra(FloatingOrbService.EXTRA_START_VOICE)
            viewModel.selectTab(MacDiveTab.HOME)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                viewModel.startVoiceListening()
            }
        }
        val taskAction = intent.getStringExtra("extra_run_task_action")
        val taskPayload = intent.getStringExtra("extra_run_task_payload")
        if (!taskAction.isNullOrBlank()) {
            intent.removeExtra("extra_run_task_action")
            intent.removeExtra("extra_run_task_payload")
            viewModel.handleIncomingTaskIntent(taskAction, taskPayload)
        }
    }
}

@Composable
private fun MacDiveApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val hardware by viewModel.hardware.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val memories by viewModel.memories.collectAsStateWithLifecycle()
    val routines by viewModel.routines.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val protectedApps by viewModel.protectedApps.collectAsStateWithLifecycle()
    val commandInput by viewModel.commandInput.collectAsStateWithLifecycle()
    val privacySearch by viewModel.privacySearch.collectAsStateWithLifecycle()
    val orbRunning by viewModel.orbRunning.collectAsStateWithLifecycle()
    val activeProtected by viewModel.activeProtectedPackage.collectAsStateWithLifecycle()
    val pendingConfirmation by viewModel.pendingConfirmation.collectAsStateWithLifecycle()
    val uiBanner by viewModel.uiBanner.collectAsStateWithLifecycle()
    val accessibilityEnabled by viewModel.accessibilityEnabled.collectAsStateWithLifecycle()
    val phoneMapSummary by viewModel.phoneMapSummary.collectAsStateWithLifecycle()
    val hfQuery by viewModel.hfQuery.collectAsStateWithLifecycle()
    val hfModels by viewModel.hfModels.collectAsStateWithLifecycle()
    val hfIsLive by viewModel.hfIsLive.collectAsStateWithLifecycle()
    val hfLoading by viewModel.hfLoading.collectAsStateWithLifecycle()
    val hfError by viewModel.hfError.collectAsStateWithLifecycle()
    val installedModels by viewModel.installedModels.collectAsStateWithLifecycle()
    val freeStorageLabel by viewModel.freeStorageLabel.collectAsStateWithLifecycle()
    val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val isImportingModel by viewModel.isImportingModel.collectAsStateWithLifecycle()
    val modelStatusMessage by viewModel.modelStatusMessage.collectAsStateWithLifecycle()
    val selectedRepoForFiles by viewModel.selectedRepoForFiles.collectAsStateWithLifecycle()
    val repoFiles by viewModel.repoFiles.collectAsStateWithLifecycle()
    val repoFilesLoading by viewModel.repoFilesLoading.collectAsStateWithLifecycle()
    val llmStatus by viewModel.llmStatus.collectAsStateWithLifecycle()
    val agentRunState by viewModel.agentRunState.collectAsStateWithLifecycle()
    val llmTestStatus by viewModel.llmTestStatus.collectAsStateWithLifecycle()
    val fetchedRemoteModels by viewModel.fetchedRemoteModels.collectAsStateWithLifecycle()
    val fetchingRemoteModels by viewModel.fetchingRemoteModels.collectAsStateWithLifecycle()
    val lastPipelineTiming by viewModel.lastPipelineTiming.collectAsStateWithLifecycle()

    var micPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionGranted = granted
        if (granted) {
            viewModel.startVoiceListening()
        }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* handled gracefully */ }

    val modelImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalModel(uri)
        }
    }

    val systemSpeechLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else {
            null
        }
        viewModel.onSystemSpeechResult(spoken)
    }

    LaunchedEffect(voiceState.needsSystemDialogFallback) {
        if (voiceState.needsSystemDialogFallback) {
            viewModel.consumeSystemSpeechFallback()
            val localeTag = settings.voiceLanguage.localeTag
            val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "MACdive sun raha hai — boliye…")
            }
            runCatching { systemSpeechLauncher.launch(speechIntent) }
                .onFailure { viewModel.onSystemSpeechResult(null) }
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notifGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!notifGranted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSystemState()
                micPermissionGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Back gesture from secondary tabs returns to Home voice hub
    BackHandler(enabled = currentTab != MacDiveTab.HOME) {
        viewModel.selectTab(MacDiveTab.HOME)
    }

    val onMicTap: () -> Unit = {
        if (voiceState.isListening) {
            viewModel.stopVoiceListening()
        } else if (micPermissionGranted) {
            viewModel.startVoiceListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .drawBehind {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(CyanGlow.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.22f),
                        radius = size.minDimension * 0.72f,
                    ),
                    radius = size.minDimension * 0.72f,
                    center = Offset(size.width * 0.5f, size.height * 0.22f),
                )
            }
            .statusBarsPadding(),
    ) {
        val useRail = maxWidth >= 600.dp
        val contentBottomPadding = PaddingValues(bottom = 12.dp)

        if (useRail) {
            Row(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
                MacDiveNavigationRail(
                    currentTab = currentTab,
                    onSelect = viewModel::selectTab,
                )
                Box(modifier = Modifier.weight(1f)) {
                    ScreenRouter(
                        currentTab = currentTab,
                        viewModel = viewModel,
                        settings = settings,
                        hardware = hardware,
                        voiceState = voiceState,
                        tasks = tasks,
                        memories = memories,
                        routines = routines,
                        logs = logs,
                        protectedApps = protectedApps,
                        commandInput = commandInput,
                        privacySearch = privacySearch,
                        orbRunning = orbRunning,
                        activeProtected = activeProtected,
                        pendingConfirmation = pendingConfirmation,
                        uiBanner = uiBanner,
                        micPermissionGranted = micPermissionGranted,
                        accessibilityEnabled = accessibilityEnabled,
                        hfQuery = hfQuery,
                        hfModels = hfModels,
                        hfIsLive = hfIsLive,
                        hfLoading = hfLoading,
                        hfError = hfError,
                        installedModels = installedModels,
                        freeStorageLabel = freeStorageLabel,
                        downloadProgress = downloadProgress,
                        isImportingModel = isImportingModel,
                        modelStatusMessage = modelStatusMessage,
                        selectedRepoForFiles = selectedRepoForFiles,
                        repoFiles = repoFiles,
                        repoFilesLoading = repoFilesLoading,
                        llmStatus = llmStatus,
                        agentRunState = agentRunState,
                        llmTestStatus = llmTestStatus,
                        fetchedRemoteModels = fetchedRemoteModels,
                        fetchingRemoteModels = fetchingRemoteModels,
                        lastPipelineTiming = lastPipelineTiming,
                        phoneMapSummary = phoneMapSummary,
                        onImportLocalModel = { modelImportLauncher.launch(arrayOf("*/*")) },
                        onMicTap = onMicTap,
                        onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        contentBottomPadding = contentBottomPadding,
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .imePadding(),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ScreenRouter(
                        currentTab = currentTab,
                        viewModel = viewModel,
                        settings = settings,
                        hardware = hardware,
                        voiceState = voiceState,
                        tasks = tasks,
                        memories = memories,
                        routines = routines,
                        logs = logs,
                        protectedApps = protectedApps,
                        commandInput = commandInput,
                        privacySearch = privacySearch,
                        orbRunning = orbRunning,
                        activeProtected = activeProtected,
                        pendingConfirmation = pendingConfirmation,
                        uiBanner = uiBanner,
                        micPermissionGranted = micPermissionGranted,
                        accessibilityEnabled = accessibilityEnabled,
                        hfQuery = hfQuery,
                        hfModels = hfModels,
                        hfIsLive = hfIsLive,
                        hfLoading = hfLoading,
                        hfError = hfError,
                        installedModels = installedModels,
                        freeStorageLabel = freeStorageLabel,
                        downloadProgress = downloadProgress,
                        isImportingModel = isImportingModel,
                        modelStatusMessage = modelStatusMessage,
                        selectedRepoForFiles = selectedRepoForFiles,
                        repoFiles = repoFiles,
                        repoFilesLoading = repoFilesLoading,
                        llmStatus = llmStatus,
                        agentRunState = agentRunState,
                        llmTestStatus = llmTestStatus,
                        fetchedRemoteModels = fetchedRemoteModels,
                        fetchingRemoteModels = fetchingRemoteModels,
                        lastPipelineTiming = lastPipelineTiming,
                        phoneMapSummary = phoneMapSummary,
                        onImportLocalModel = { modelImportLauncher.launch(arrayOf("*/*")) },
                        onMicTap = onMicTap,
                        onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        contentBottomPadding = contentBottomPadding,
                    )
                }
                MacDiveFloatingNavBar(
                    currentTab = currentTab,
                    onSelect = viewModel::selectTab,
                )
            }
        }
    }
}

@Composable
private fun ScreenRouter(
    currentTab: MacDiveTab,
    viewModel: MainViewModel,
    settings: com.example.data.local.MacDiveSettings,
    hardware: com.example.core.DeviceHardwareSnapshot,
    voiceState: com.example.voice.VoiceUiState,
    tasks: List<com.example.data.local.ScheduledTaskEntity>,
    memories: List<com.example.core.agent.MemoryEntry>,
    routines: List<com.example.core.agent.LearnedRoutine>,
    logs: List<com.example.data.local.CommandLogEntity>,
    protectedApps: List<com.example.data.local.ProtectedAppEntity>,
    commandInput: String,
    privacySearch: String,
    orbRunning: Boolean,
    activeProtected: String?,
    pendingConfirmation: com.example.ui.PendingConfirmation?,
    uiBanner: String?,
    micPermissionGranted: Boolean,
    accessibilityEnabled: Boolean,
    hfQuery: String,
    hfModels: List<com.example.data.HfModelItem>,
    hfIsLive: Boolean,
    hfLoading: Boolean,
    hfError: String?,
    installedModels: List<com.example.data.InstalledLocalModel>,
    freeStorageLabel: String,
    downloadProgress: com.example.data.DownloadProgress?,
    isImportingModel: Boolean,
    modelStatusMessage: String?,
    selectedRepoForFiles: com.example.data.HfModelItem?,
    repoFiles: List<com.example.data.HfRepoFile>,
    repoFilesLoading: Boolean,
    llmStatus: com.example.core.LocalLlmStatus,
    agentRunState: com.example.core.AgentRunState,
    llmTestStatus: String?,
    fetchedRemoteModels: Map<String, List<String>>,
    fetchingRemoteModels: Boolean,
    lastPipelineTiming: com.example.voice.PipelineTiming?,
    phoneMapSummary: com.example.core.PhoneMapSummary,
    onImportLocalModel: () -> Unit,
    onMicTap: () -> Unit,
    onRequestMic: () -> Unit,
    contentBottomPadding: PaddingValues,
) {
    when (currentTab) {
        MacDiveTab.HOME -> HomeScreen(
            settings = settings,
            hardware = hardware,
            voiceState = voiceState,
            tasks = tasks,
            logs = logs,
            commandInput = commandInput,
            orbRunning = orbRunning,
            micPermissionGranted = micPermissionGranted,
            accessibilityEnabled = accessibilityEnabled,
            phoneMapSummary = phoneMapSummary,
            activeProtectedPackage = activeProtected,
            agentRunState = agentRunState,
            pendingConfirmation = pendingConfirmation,
            bannerMessage = uiBanner,
            onMicClick = onMicTap,
            onRequestMic = onRequestMic,
            onCommandInputChange = viewModel::updateCommandInput,
            onSubmitCommand = viewModel::submitTypedCommand,
            onQuickCommand = viewModel::executeCommand,
            onToggleTorch = viewModel::toggleTorchQuick,
            onOpenWifi = viewModel::openWifiQuick,
            onCheckBattery = viewModel::announceBatteryQuick,
            onToggleOrb = viewModel::toggleOrbQuick,
            onScanPhoneMap = viewModel::scanPhoneMap,
            onToggleCursorBubble = viewModel::setCursorBubbleEnabled,
            onToggleContinuousListening = viewModel::setContinuousListeningEnabled,
            onCancelAgent = viewModel::cancelAgent,
            onClearAgentPlan = viewModel::clearAgentPlan,
            onOpenAccessibilitySettings = { viewModel.deviceController.openSettingsScreen("ACCESSIBILITY") },
            onOpenOverlaySettings = { viewModel.deviceController.openSettingsScreen("OVERLAY") },
            onOpenModels = { viewModel.selectTab(MacDiveTab.MODELS) },
            onOpenTasks = { viewModel.selectTab(MacDiveTab.TASKS) },
            onClearLogs = viewModel::clearHistory,
            onDismissBanner = viewModel::dismissBanner,
            onConfirmPending = viewModel::confirmPendingAction,
            onCancelPending = viewModel::cancelPendingAction,
            bottomPadding = contentBottomPadding,
        )

        MacDiveTab.TASKS -> TasksScreen(
            tasks = tasks,
            memories = memories,
            routines = routines,
            onAddTask = viewModel::addTask,
            onToggleTask = viewModel::toggleTask,
            onDeleteTask = viewModel::deleteTask,
            onRunTaskNow = viewModel::runTaskNow,
            onAddMemory = viewModel::addMemory,
            onEditMemory = viewModel::editMemory,
            onDeleteMemory = viewModel::deleteMemory,
            onClearMemories = viewModel::clearMemories,
            onRunRoutine = viewModel::runRoutine,
            onTriggerBriefing = viewModel::triggerMorningBriefing,
            bottomPadding = contentBottomPadding,
        )

        MacDiveTab.MODELS -> ModelsScreen(
            settings = settings,
            hardware = hardware,
            ttsReady = voiceState.ttsReady,
            hindiTtsAvailable = voiceState.hindiTtsAvailable,
            accessibilityEnabled = accessibilityEnabled,
            hfQuery = hfQuery,
            hfModels = hfModels,
            hfIsLive = hfIsLive,
            hfLoading = hfLoading,
            hfError = hfError,
            installedModels = installedModels,
            llmStatus = llmStatus,
            freeStorageLabel = freeStorageLabel,
            downloadProgress = downloadProgress,
            isImportingModel = isImportingModel,
            modelStatusMessage = modelStatusMessage,
            selectedRepoForFiles = selectedRepoForFiles,
            repoFiles = repoFiles,
            repoFilesLoading = repoFilesLoading,
            onSelectEngine = viewModel::setActiveEngine,
            onHfQueryChange = viewModel::updateHfQuery,
            onSearchHf = viewModel::searchHuggingFace,
            onOpenHfModel = viewModel::openHuggingFaceModel,
            onImportLocalModel = onImportLocalModel,
            onOpenRepoFiles = viewModel::openRepoFiles,
            onDismissRepoFiles = viewModel::dismissRepoFiles,
            onDownloadRepoFile = viewModel::downloadRepoFile,
            onDownloadRecommended = viewModel::downloadRecommendedModel,
            onAssignTalkModel = viewModel::assignTalkModel,
            onAssignActionModel = viewModel::assignActionModel,
            onClearTalkModel = viewModel::clearTalkModel,
            onClearActionModel = viewModel::clearActionModel,
            onCancelDownload = viewModel::cancelDownload,
            onSelectLocalModel = viewModel::selectActiveLocalModel,
            onLoadLocalModel = viewModel::loadLocalModel,
            onUnloadLocalModel = viewModel::unloadLocalModel,
            onDeleteLocalModel = viewModel::deleteLocalModel,
            onClearModelStatus = viewModel::clearModelStatusMessage,
            onInstallHindiVoice = viewModel::openHindiVoicePackInstaller,
            onOpenAccessibilitySettings = { viewModel.deviceController.openSettingsScreen("ACCESSIBILITY") },
            onOpenOverlaySettings = { viewModel.deviceController.openSettingsScreen("OVERLAY") },
            lastPipelineTiming = lastPipelineTiming,
            onSelectSttEngine = viewModel::setSttEngine,
            onSelectActionMode = viewModel::setActionMode,
            onSelectTtsEngine = viewModel::setTtsEngine,
            onOpenOnlineAiSettings = { viewModel.selectTab(MacDiveTab.SETTINGS) },
            bottomPadding = contentBottomPadding,
        )

        MacDiveTab.PRIVACY -> PrivacyScreen(
            settings = settings,
            apps = protectedApps,
            searchQuery = privacySearch,
            accessibilityEnabled = accessibilityEnabled,
            onSearchChange = viewModel::updatePrivacySearch,
            onToggleBankingGuard = viewModel::setBankingGuard,
            onToggleRedact = viewModel::setRedactSensitive,
            onTogglePauseMic = viewModel::setPauseMicInProtected,
            onToggleHideOrb = viewModel::setHideOrbInProtected,
            onToggleConfirmRisky = viewModel::setConfirmRisky,
            onToggleAppProtected = { app, protected -> viewModel.setAppProtected(app.packageName, protected) },
            onOpenAccessibilitySettings = { viewModel.deviceController.openSettingsScreen("ACCESSIBILITY") },
            bottomPadding = contentBottomPadding,
        )

        MacDiveTab.SETTINGS -> SettingsScreen(
            settings = settings,
            hardware = hardware,
            micPermissionGranted = micPermissionGranted,
            hindiTtsAvailable = voiceState.hindiTtsAvailable,
            accessibilityEnabled = accessibilityEnabled,
            onSelectLanguage = viewModel::setVoiceLanguage,
            onToggleTts = viewModel::setTtsEnabled,
            onToggleCursorBubble = viewModel::setCursorBubbleEnabled,
            onToggleContinuousListening = viewModel::setContinuousListeningEnabled,
            onSpeechRateChange = viewModel::setSpeechRate,
            onTestVoice = viewModel::testTtsVoice,
            onInstallHindiVoice = viewModel::openHindiVoicePackInstaller,
            onRequestMicPermission = onRequestMic,
            onOpenOverlaySettings = { viewModel.deviceController.openSettingsScreen("OVERLAY") },
            onOpenAccessibilitySettings = { viewModel.deviceController.openSettingsScreen("ACCESSIBILITY") },
            onOpenDndSettings = { viewModel.deviceController.openSettingsScreen("DND") },
            llmTestStatus = llmTestStatus,
            fetchedRemoteModels = fetchedRemoteModels,
            fetchingRemoteModels = fetchingRemoteModels,
            onFetchLiveModels = viewModel::fetchLiveModels,
            onSaveLlmProvider = viewModel::saveLlmProviderConfig,
            onTestLlmProvider = viewModel::testLlmProviderConnection,
            onClearLlmApiKey = viewModel::clearLlmApiKey,
            onClearHistory = viewModel::clearHistory,
            bottomPadding = contentBottomPadding,
        )
    }
}
