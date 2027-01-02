package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.automation.TaskAlarmScheduler
import com.example.core.AgentRunState
import com.example.core.AutonomousAgent
import com.example.core.CommandParser
import com.example.core.DeviceController
import com.example.core.DeviceHardwareSnapshot
import com.example.core.GuardRuntimeState
import com.example.core.HindiSpeechFormatter
import com.example.core.HinglishAssistantBrain
import com.example.core.HinglishTransliterator
import com.example.core.LanguageDetector
import com.example.core.LocalLlmEngine
import com.example.core.LocalLlmStatus
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import com.example.core.RemoteLlmClient
import com.example.core.ReplyLanguage
import com.example.core.SecureKeyStore
import kotlinx.coroutines.delay
import com.example.data.DownloadProgress
import com.example.data.HfModelItem
import com.example.data.HfRepoFile
import com.example.data.HuggingFaceRepository
import com.example.data.InstalledLocalModel
import com.example.data.LocalModelManager
import com.example.data.MacDiveRepository
import com.example.data.RecommendedGgufModel
import com.example.data.local.CommandLogEntity
import com.example.data.local.LlmProviderPreset
import com.example.data.local.MacDiveDatabase
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import com.example.data.local.ProtectedAppEntity
import com.example.data.local.ScheduledTaskEntity
import com.example.data.local.ActionModePreset
import com.example.data.local.SettingsRepository
import com.example.data.local.SttEnginePreset
import com.example.data.local.TtsEnginePreset
import com.example.data.local.VoiceLanguage
import com.example.service.FloatingOrbService
import com.example.voice.PipelineTiming
import com.example.voice.VoiceManager
import com.example.voice.VoiceUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class MacDiveTab(val route: String, val label: String) {
    HOME("home", "Home"),
    TASKS("tasks", "Tasks"),
    MODELS("models", "Models"),
    PRIVACY("privacy", "Privacy"),
    SETTINGS("settings", "Settings"),
}

sealed interface PendingConfirmation {
    data class DialCall(val target: String, val originalText: String) : PendingConfirmation
    data class SendSms(val recipient: String, val body: String, val originalText: String) : PendingConfirmation
    data class AgentRiskyAction(val prompt: String, val goal: String) : PendingConfirmation
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = MacDiveRepository(MacDiveDatabase.getInstance(appContext))
    private val settingsRepository = SettingsRepository(appContext)
    private val huggingFaceRepository = HuggingFaceRepository()
    private val localModelManager = LocalModelManager(appContext)
    val deviceController = DeviceController(appContext)
    @Volatile private var cancelDownloadFlag = false

    private val voiceManager = VoiceManager(appContext) { spokenText ->
        executeCommand(spokenText)
    }

    private val _currentTab = MutableStateFlow(MacDiveTab.HOME)
    val currentTab: StateFlow<MacDiveTab> = _currentTab.asStateFlow()

    private val _commandInput = MutableStateFlow("")
    val commandInput: StateFlow<String> = _commandInput.asStateFlow()

    private val _privacySearch = MutableStateFlow("")
    val privacySearch: StateFlow<String> = _privacySearch.asStateFlow()

    private val _hfQuery = MutableStateFlow("Qwen")
    val hfQuery: StateFlow<String> = _hfQuery.asStateFlow()

    private val _hfModels = MutableStateFlow<List<HfModelItem>>(emptyList())
    val hfModels: StateFlow<List<HfModelItem>> = _hfModels.asStateFlow()

    private val _hfIsLive = MutableStateFlow(false)
    val hfIsLive: StateFlow<Boolean> = _hfIsLive.asStateFlow()

    private val _hfLoading = MutableStateFlow(false)
    val hfLoading: StateFlow<Boolean> = _hfLoading.asStateFlow()

    private val _hfError = MutableStateFlow<String?>(null)
    val hfError: StateFlow<String?> = _hfError.asStateFlow()

    private val _installedModels = MutableStateFlow<List<InstalledLocalModel>>(emptyList())
    val installedModels: StateFlow<List<InstalledLocalModel>> = _installedModels.asStateFlow()

    private val _freeStorageLabel = MutableStateFlow("")
    val freeStorageLabel: StateFlow<String> = _freeStorageLabel.asStateFlow()

    private val _downloadProgress = MutableStateFlow<DownloadProgress?>(null)
    val downloadProgress: StateFlow<DownloadProgress?> = _downloadProgress.asStateFlow()

    private val _isImportingModel = MutableStateFlow(false)
    val isImportingModel: StateFlow<Boolean> = _isImportingModel.asStateFlow()

    private val _modelStatusMessage = MutableStateFlow<String?>(null)
    val modelStatusMessage: StateFlow<String?> = _modelStatusMessage.asStateFlow()

    private val _selectedRepoForFiles = MutableStateFlow<HfModelItem?>(null)
    val selectedRepoForFiles: StateFlow<HfModelItem?> = _selectedRepoForFiles.asStateFlow()

    private val _repoFiles = MutableStateFlow<List<HfRepoFile>>(emptyList())
    val repoFiles: StateFlow<List<HfRepoFile>> = _repoFiles.asStateFlow()

    private val _repoFilesLoading = MutableStateFlow(false)
    val repoFilesLoading: StateFlow<Boolean> = _repoFilesLoading.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _uiBanner = MutableStateFlow<String?>(null)
    val uiBanner: StateFlow<String?> = _uiBanner.asStateFlow()

    private val _accessibilityEnabled = MutableStateFlow(deviceController.isAccessibilityServiceEnabled())
    val accessibilityEnabled: StateFlow<Boolean> = _accessibilityEnabled.asStateFlow()

    val settings: StateFlow<MacDiveSettings> = settingsRepository.settingsFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        MacDiveSettings(),
    )

    val tasks: StateFlow<List<ScheduledTaskEntity>> = repository.tasks.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val logs: StateFlow<List<CommandLogEntity>> = repository.logs.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    val protectedApps: StateFlow<List<ProtectedAppEntity>> = repository.protectedApps.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )

    private val _llmTestStatus = MutableStateFlow<String?>(null)
    val llmTestStatus: StateFlow<String?> = _llmTestStatus.asStateFlow()

    private val _fetchedRemoteModels = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val fetchedRemoteModels: StateFlow<Map<String, List<String>>> = _fetchedRemoteModels.asStateFlow()

    private val _fetchingRemoteModels = MutableStateFlow(false)
    val fetchingRemoteModels: StateFlow<Boolean> = _fetchingRemoteModels.asStateFlow()

    private val _lastPipelineTiming = MutableStateFlow<PipelineTiming?>(null)
    val lastPipelineTiming: StateFlow<PipelineTiming?> = _lastPipelineTiming.asStateFlow()

    val hardware: StateFlow<DeviceHardwareSnapshot> = deviceController.snapshot
    val voiceState: StateFlow<VoiceUiState> = voiceManager.state
    val activeProtectedPackage: StateFlow<String?> = GuardRuntimeState.activeProtectedPackage
    val orbRunning: StateFlow<Boolean> = GuardRuntimeState.orbServiceRunning
    val llmStatus: StateFlow<LocalLlmStatus> = LocalLlmEngine.status
    val agentRunState: StateFlow<AgentRunState> = AutonomousAgent.runState
    val phoneMapSummary: StateFlow<com.example.core.PhoneMapSummary> = com.example.core.PhoneMapStore.summary
    val memories: StateFlow<List<com.example.core.agent.MemoryEntry>> = com.example.core.agent.MemoryAndHabitEngine.memories
    val routines: StateFlow<List<com.example.core.agent.LearnedRoutine>> = com.example.core.agent.MemoryAndHabitEngine.routines

    init {
        com.example.core.agent.MemoryAndHabitEngine.init(appContext)
        deviceController.startMonitoring()
        TaskAlarmScheduler.ensureNotificationChannel(appContext)
        viewModelScope.launch {
            repository.ensureSeeded()
        }
        viewModelScope.launch {
            settingsRepository.settingsFlow.collectLatest { s ->
                GuardRuntimeState.bankingGuardEnabled = s.bankingGuardEnabled
                GuardRuntimeState.pauseMicInProtected = s.pauseMicInProtected
                GuardRuntimeState.hideOrbInProtected = s.hideOrbInProtected
                voiceManager.setContinuousMode(s.continuousListeningEnabled)
            }
        }
        viewModelScope.launch {
            repository.protectedApps.collectLatest { list ->
                GuardRuntimeState.protectedPackages = list.filter { it.isProtected }.map { it.packageName }.toSet()
            }
        }
    }

    fun refreshSystemState() {
        deviceController.refreshSnapshot()
        _accessibilityEnabled.value = deviceController.isAccessibilityServiceEnabled()
    }

    fun selectTab(tab: MacDiveTab) {
        _currentTab.value = tab
        if (tab == MacDiveTab.MODELS || tab == MacDiveTab.PRIVACY || tab == MacDiveTab.SETTINGS) {
            refreshSystemState()
        }
        if (tab == MacDiveTab.MODELS) {
            refreshInstalledModels()
            if (_hfModels.value.isEmpty() && !_hfLoading.value) {
                searchHuggingFace(_hfQuery.value)
            }
        }
    }

    fun updateCommandInput(value: String) {
        _commandInput.value = value
    }

    fun updatePrivacySearch(value: String) {
        _privacySearch.value = value
    }

    fun dismissBanner() {
        _uiBanner.value = null
        voiceManager.clearError()
    }

    fun startVoiceListening() {
        val currentSettings = settings.value
        val activeProtected = GuardRuntimeState.activeProtectedPackage.value
        if (activeProtected != null && currentSettings.bankingGuardEnabled && currentSettings.pauseMicInProtected) {
            _uiBanner.value = "Mic paused while protected app is active."
            return
        }
        // Stop overlay mic capture first so both never compete for AudioRecord
        FloatingOrbService.stopCapture(appContext)
        val sttKey = currentSettings.sttEngine.requiredKeyProvider?.let { provider ->
            SecureKeyStore.decrypt(currentSettings.encryptedKeyFor(provider))
        }.orEmpty()
        val geminiModel = currentSettings.savedModelFor(LlmProviderPreset.GEMINI)
            .takeIf { it.isNotBlank() } ?: "gemini-3.8-flash"
        voiceManager.startListeningWithPipeline(
            language = currentSettings.voiceLanguage,
            sttEngine = currentSettings.sttEngine,
            sttApiKey = sttKey,
            geminiModelId = geminiModel,
            keepContinuous = currentSettings.continuousListeningEnabled,
        )
    }

    fun stopVoiceListening() {
        voiceManager.stopListening()
    }

    fun consumeSystemSpeechFallback() {
        voiceManager.consumeSystemDialogFallback()
    }

    fun onSystemSpeechResult(text: String?) {
        voiceManager.onSystemDialogResult(text)
    }

    fun submitTypedCommand() {
        val text = _commandInput.value.trim()
        if (text.isEmpty()) return
        _commandInput.value = ""
        executeCommand(text)
    }

    fun executeCommand(rawText: String) {
        val trimmed = HinglishTransliterator.toHinglish(rawText.trim())
        if (trimmed.isEmpty()) return
        val currentSettings = settings.value
        val displayUserText = if (currentSettings.redactSensitiveEnabled) {
            PrivacyRedactor.redact(trimmed)
        } else {
            trimmed
        }

        viewModelScope.launch {
            repository.addLog(displayUserText, isUser = true)
            val direct = CommandParser.parse(
                raw = trimmed,
                engine = currentSettings.activeEngine,
                bankingGuardEnabled = currentSettings.bankingGuardEnabled,
            )
            // Keep interactive dialogs & Room scheduling in MainViewModel
            val needsViewModelHandler = direct is ParsedCommand.Call ||
                direct is ParsedCommand.Sms ||
                direct is ParsedCommand.ScheduleTask ||
                direct is ParsedCommand.ToggleOrb
            val chained = HinglishAssistantBrain.splitChainedSteps(trimmed, currentSettings.activeEngine)
            if (chained.size >= 2 || direct is ParsedCommand.Unknown || !needsViewModelHandler) {
                val thinkStart = System.currentTimeMillis()
                val outcome = AutonomousAgent.runGoal(
                    goal = trimmed,
                    settings = currentSettings,
                    deviceController = deviceController,
                    speechConfidence = voiceManager.state.value.lastConfidence,
                )
                val thinkMs = System.currentTimeMillis() - thinkStart
                val sttMs = voiceManager.state.value.lastSttMs
                _lastPipelineTiming.value = PipelineTiming(
                    sttMs = sttMs,
                    thinkMs = thinkMs,
                    totalMs = sttMs + thinkMs,
                    sttLabel = voiceManager.state.value.activeSttLabel,
                    brainLabel = AutonomousAgent.activeBrainLabel(currentSettings),
                )
                if (outcome.requiresConfirmation && !outcome.confirmationPrompt.isNullOrBlank()) {
                    _pendingConfirmation.value = PendingConfirmation.AgentRiskyAction(
                        prompt = outcome.confirmationPrompt,
                        goal = trimmed,
                    )
                }
                val redactedReply = if (currentSettings.redactSensitiveEnabled) PrivacyRedactor.redact(outcome.reply) else outcome.reply
                val replyLang = LanguageDetector.detect(trimmed, currentSettings.voiceLanguage)
                val safeReply = if (replyLang == ReplyLanguage.HINDI_DEVANAGARI || LanguageDetector.devanagariRatio(redactedReply) >= 0.25f) {
                    redactedReply
                } else {
                    HinglishTransliterator.toHinglish(redactedReply)
                }
                repository.addLog(safeReply, isUser = false, isBlocked = outcome.blocked, actionLabel = outcome.actionLabel)
                val openAiKey = if (currentSettings.ttsEngine == TtsEnginePreset.OPENAI_TTS) {
                    SecureKeyStore.decrypt(currentSettings.encryptedKeyFor(LlmProviderPreset.OPENAI))
                } else ""
                val geminiKey = if (currentSettings.ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS) {
                    SecureKeyStore.decrypt(currentSettings.encryptedKeyFor(LlmProviderPreset.GEMINI))
                } else ""
                voiceManager.speak(
                    text = safeReply,
                    language = currentSettings.voiceLanguage,
                    rate = currentSettings.speechRate,
                    enabled = currentSettings.ttsEnabled,
                    ttsEngine = currentSettings.ttsEngine,
                    openAiApiKey = openAiKey,
                    geminiApiKey = geminiKey,
                )
            } else {
                handleParsedCommand(direct, currentSettings)
            }
        }
    }

    private suspend fun handleParsedCommand(parsed: ParsedCommand, s: MacDiveSettings) {
        var blocked = false
        var label: String? = null
        val reply: String = when (parsed) {
            is ParsedCommand.Blocked -> {
                blocked = true
                label = "GUARD"
                parsed.reason
            }
            is ParsedCommand.Torch -> {
                label = "TORCH"
                deviceController.setTorch(parsed.on).getOrElse {
                    it.localizedMessage ?: "Flashlight unavailable."
                }
            }
            is ParsedCommand.BatteryStatus -> {
                label = "SYSTEM"
                deviceController.refreshSnapshot()
                val snap = deviceController.snapshot.value
                val charging = if (snap.isCharging) " aur charge ho rahi hai" else ""
                if (s.activeEngine == ParserEngine.LOCAL_FAST) {
                    "Battery ${snap.batteryPercent}%${if (snap.isCharging) " (Charging)" else ""}."
                } else {
                    "Battery abhi ${snap.batteryPercent}% hai$charging."
                }
            }
            is ParsedCommand.RamStatus -> {
                label = "RAM"
                deviceController.getRamReport(LanguageDetector.detect("", s.voiceLanguage))
            }
            is ParsedCommand.StorageStatus -> {
                label = "STORAGE"
                deviceController.getStorageReport(LanguageDetector.detect("", s.voiceLanguage))
            }
            is ParsedCommand.DeviceInfo -> {
                label = "DEVICE"
                deviceController.getDeviceInfoReport(LanguageDetector.detect("", s.voiceLanguage))
            }
            is ParsedCommand.RecentDownloads -> {
                label = "FILES"
                deviceController.openRecentDownloads(parsed.query, LanguageDetector.detect(parsed.query, s.voiceLanguage))
            }
            is ParsedCommand.TimeAndDate -> {
                label = "CLOCK"
                val fmt = SimpleDateFormat("hh:mm a, EEEE, dd MMM", Locale.getDefault())
                if (s.activeEngine == ParserEngine.LOCAL_FAST) fmt.format(Date()) else "Abhi ${fmt.format(Date())} ho rahe hain."
            }
            is ParsedCommand.OpenSettings -> {
                label = "SETTINGS"
                deviceController.openSettingsScreen(parsed.target)
            }
            is ParsedCommand.RingerMode -> {
                label = "AUDIO"
                deviceController.setRingerMode(parsed.mode).getOrElse {
                    it.localizedMessage ?: "Could not change ringer mode."
                }
            }
            is ParsedCommand.Volume -> {
                label = "AUDIO"
                deviceController.adjustVolume(parsed.direction)
            }
            is ParsedCommand.Brightness -> {
                label = "DISPLAY"
                deviceController.adjustBrightness(parsed.direction)
            }
            is ParsedCommand.MediaControl -> {
                label = "MEDIA"
                deviceController.controlMedia(parsed.action)
            }
            is ParsedCommand.WhatsAppMessage -> {
                label = "WHATSAPP"
                deviceController.composeWhatsApp(parsed.recipient, parsed.message)
            }
            is ParsedCommand.SetTimer -> {
                label = "TIMER"
                deviceController.startTimer(parsed.seconds, parsed.label)
            }
            is ParsedCommand.SetAlarm -> {
                label = "ALARM"
                deviceController.setAlarm(parsed.hour, parsed.minute, parsed.label)
            }
            is ParsedCommand.ScheduleTask -> {
                label = "TASK"
                val entity = ScheduledTaskEntity(
                    title = parsed.title,
                    hour = parsed.hour,
                    minute = parsed.minute,
                    repeatMode = parsed.repeatMode,
                    actionType = parsed.actionType,
                    payload = parsed.payload,
                    enabled = true,
                )
                val newId = repository.addTask(entity)
                TaskAlarmScheduler.schedule(appContext, entity.copy(id = newId))
                "Scheduled \"${entity.title}\" at ${entity.formattedTime} (${entity.repeatMode.lowercase(Locale.ROOT)})."
            }
            is ParsedCommand.Call -> {
                label = "CALL"
                if (s.confirmRiskyActions) {
                    _pendingConfirmation.value = PendingConfirmation.DialCall(parsed.target, parsed.target)
                    "Ready to dial ${parsed.target.ifBlank { "a number" }} — confirm to open dialer."
                } else {
                    deviceController.openDialer(parsed.target)
                }
            }
            is ParsedCommand.Sms -> {
                label = "SMS"
                if (s.confirmRiskyActions) {
                    _pendingConfirmation.value = PendingConfirmation.SendSms(parsed.recipient, parsed.message, parsed.message)
                    "Ready to compose SMS — confirm to continue."
                } else {
                    deviceController.composeSms(parsed.recipient, parsed.message)
                }
            }
            is ParsedCommand.SearchYouTube -> {
                label = "YOUTUBE"
                deviceController.searchYouTube(parsed.query)
            }
            is ParsedCommand.SearchWeb -> {
                label = "SEARCH"
                deviceController.searchWeb(parsed.query)
            }
            is ParsedCommand.Navigate -> {
                label = "MAPS"
                deviceController.navigateMaps(parsed.destination)
            }
            is ParsedCommand.OpenApp -> {
                label = "APP"
                HinglishAssistantBrain.lastOpenedApp = parsed.appName
                deviceController.launchAppByName(parsed.appName)
            }
            is ParsedCommand.ClickScreen -> {
                label = "TAP"
                deviceController.clickScreenText(parsed.target)
            }
            is ParsedCommand.TypeOnScreen -> {
                label = "TYPE"
                deviceController.typeOnScreen(parsed.text, parsed.submit)
            }
            is ParsedCommand.ScrollScreen -> {
                label = "GESTURE"
                deviceController.scrollScreen(parsed.direction)
            }
            is ParsedCommand.ReadScreen -> {
                label = "SCREEN"
                deviceController.readScreen()
            }
            is ParsedCommand.ScanPhoneMap -> {
                label = "MAP"
                deviceController.scanAndMapPhoneScreens()
            }
            is ParsedCommand.CursorDemo -> {
                label = "CURSOR"
                deviceController.runCursorDemo()
            }
            is ParsedCommand.OpenSystemAssistant -> {
                label = "PHONE AI"
                deviceController.launchSystemAssistant()
            }
            is ParsedCommand.AccessibilityGlobal -> {
                label = "CONTROL"
                deviceController.performAccessibilityAction(parsed.action)
            }
            is ParsedCommand.ToggleOrb -> {
                label = "CURSOR"
                setOrbEnabled(parsed.enable)
            }
            is ParsedCommand.Help -> {
                label = "HELP"
                parsed.message
            }
            is ParsedCommand.Unknown -> {
                val lower = parsed.raw.trim().lowercase(Locale.ROOT)
                if (lower in listOf("chup", "chup raho", "stop talking", "ruk jao", "bas", "shant", "be quiet")) {
                    voiceManager.stopSpeaking()
                }
                val conv = HinglishAssistantBrain.respondConversational(
                    raw = parsed.raw,
                    engine = s.activeEngine,
                    batteryPercent = deviceController.snapshot.value.batteryPercent,
                )
                if (conv != null) {
                    label = s.activeEngine.shortLabel.uppercase(Locale.ROOT)
                    conv
                } else if (LocalLlmEngine.isReady || s.talkLocalModelPath.isNotBlank() || s.activeLocalModelPath.isNotBlank()) {
                    val ready = LocalLlmEngine.ensureModelLoadedForRole(
                        preferredPath = s.talkLocalModelPath.ifBlank { s.activeLocalModelPath },
                        fallbackPath = s.actionLocalModelPath.ifBlank { s.activeLocalModelPath },
                    )
                    if (!ready) {
                        label = "LOCAL AI"
                        return@handleParsedCommand repository.addLog(
                            "Talk model load nahi hua — Models tab se Qwen2.5 1.5B ya 0.5B select karein.",
                            isUser = false,
                            isBlocked = false,
                            actionLabel = label,
                        )
                    }
                    val llmRes = LocalLlmEngine.generateHinglishReply(
                        userText = parsed.raw,
                        language = s.voiceLanguage,
                    )
                    llmRes.getOrElse { err ->
                        label = "LOCAL AI"
                        return@handleParsedCommand repository.addLog(
                            "Local AI error: ${err.localizedMessage ?: "failed"}",
                            isUser = false,
                            isBlocked = false,
                            actionLabel = label,
                        )
                    }.let { aiReply ->
                        val tokLabel = if (aiReply.tokensPerSecond > 0f) {
                            "LOCAL AI • %.1f tok/s".format(aiReply.tokensPerSecond)
                        } else {
                            "LOCAL AI"
                        }
                        label = tokLabel
                        val cmd = aiReply.action
                        if (cmd != null && (!s.bankingGuardEnabled || !PrivacyRedactor.isRiskyBankingCommand(parsed.raw))) {
                            val actionMsg = executeQuickFollowUpAction(cmd)
                            if (aiReply.text.isNotBlank()) aiReply.text else actionMsg
                        } else {
                            aiReply.text
                        }
                    }
                } else {
                    label = "TIP"
                    if (HindiSpeechFormatter.isHindiVoice(s.voiceLanguage)) {
                        "Samajh nahi aaya bhai — bolo \"YouTube kholo\", \"songs search karo\", ya \"scroll down\"."
                    } else {
                        "Didn't catch that — try \"open YouTube\", \"search biryani on YouTube\", or \"scroll down\"."
                    }
                }
            }
        }

        val redactedReply = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(reply) else reply
        val safeReply = if (s.voiceLanguage == VoiceLanguage.HINDI || LanguageDetector.devanagariRatio(redactedReply) >= 0.25f) {
            redactedReply
        } else {
            HinglishTransliterator.toHinglish(redactedReply)
        }
        repository.addLog(safeReply, isUser = false, isBlocked = blocked, actionLabel = label)
        voiceManager.speak(safeReply, s.voiceLanguage, s.speechRate, s.ttsEnabled)
    }

    private fun executeQuickFollowUpAction(cmd: ParsedCommand): String {
        return when (cmd) {
            is ParsedCommand.OpenApp -> deviceController.launchAppByName(cmd.appName)
            is ParsedCommand.ClickScreen -> deviceController.clickScreenText(cmd.target)
            is ParsedCommand.TypeOnScreen -> deviceController.typeOnScreen(cmd.text, cmd.submit)
            is ParsedCommand.ScrollScreen -> deviceController.scrollScreen(cmd.direction)
            is ParsedCommand.AccessibilityGlobal -> deviceController.performAccessibilityAction(cmd.action)
            is ParsedCommand.ReadScreen -> deviceController.readScreen()
            else -> ""
        }
    }

    fun confirmPendingAction() {
        val pending = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        viewModelScope.launch {
            val s = settings.value
            val msg = when (pending) {
                is PendingConfirmation.DialCall -> deviceController.openDialer(pending.target)
                is PendingConfirmation.SendSms -> deviceController.composeSms(pending.recipient, pending.body)
                is PendingConfirmation.AgentRiskyAction -> AutonomousAgent.runGoal(
                    goal = pending.goal,
                    settings = s,
                    deviceController = deviceController,
                    confirmedRisky = true,
                ).reply
            }
            repository.addLog(msg, isUser = false, actionLabel = "CONFIRMED")
            voiceManager.speak(msg, s.voiceLanguage, s.speechRate, s.ttsEnabled)
        }
    }

    fun cancelPendingAction() {
        _pendingConfirmation.value = null
    }

    fun toggleTorchQuick() {
        val res = deviceController.toggleTorch()
        val msg = res.getOrElse { it.localizedMessage ?: "Flashlight unavailable." }
        viewModelScope.launch {
            repository.addLog(msg, isUser = false, actionLabel = "TORCH")
        }
    }

    fun openWifiQuick() {
        val msg = deviceController.openSettingsScreen("WIFI")
        viewModelScope.launch {
            repository.addLog(msg, isUser = false, actionLabel = "SETTINGS")
        }
    }

    fun announceBatteryQuick() {
        executeCommand("battery")
    }

    fun toggleOrbQuick() {
        val msg = setOrbEnabled(!orbRunning.value)
        viewModelScope.launch {
            repository.addLog(msg, isUser = false, actionLabel = "ORB")
        }
    }

    fun scanPhoneMap() {
        if (!deviceController.isAccessibilityServiceEnabled()) {
            deviceController.openSettingsScreen("ACCESSIBILITY")
            _uiBanner.value = "Pehle MACdive Control (Accessibility) ON karein — phir Phone Map scan chalega."
            return
        }
        viewModelScope.launch {
            val result = deviceController.scanAndMapPhoneScreens()
            repository.addLog(result, isUser = false, actionLabel = "PHONE MAP")
            voiceManager.speak(result, settings.value.voiceLanguage, settings.value.speechRate, settings.value.ttsEnabled)
        }
    }

    private fun setOrbEnabled(enable: Boolean): String {
        return if (!enable) {
            FloatingOrbService.stop(appContext)
            "Live voice cursor stopped."
        } else {
            if (!Settings.canDrawOverlays(appContext)) {
                deviceController.openSettingsScreen("OVERLAY")
                "Grant 'Display over other apps' permission to launch the live voice cursor."
            } else {
                FloatingOrbService.start(appContext)
                if (!deviceController.isAccessibilityServiceEnabled()) {
                    "Live cursor started! Enable MACdive Control in Accessibility to tap, type & scroll inside any app."
                } else {
                    "Live cursor active! Tap the floating mic over any app and say click, type, or scroll."
                }
            }
        }
    }

    fun addTask(
        title: String,
        hour: Int,
        minute: Int,
        repeatMode: String,
        actionType: String,
        payload: String,
    ) {
        viewModelScope.launch {
            val task = ScheduledTaskEntity(
                title = title.trim().ifEmpty { "Scheduled Task" },
                hour = hour.coerceIn(0, 23),
                minute = minute.coerceIn(0, 59),
                repeatMode = repeatMode,
                actionType = actionType,
                payload = payload.trim().ifEmpty { title.trim() },
                enabled = true,
            )
            val id = repository.addTask(task)
            TaskAlarmScheduler.schedule(appContext, task.copy(id = id))
        }
    }

    fun toggleTask(task: ScheduledTaskEntity) {
        viewModelScope.launch {
            val next = !task.enabled
            repository.setTaskEnabled(task.id, next)
            if (next) {
                TaskAlarmScheduler.schedule(appContext, task.copy(enabled = true))
            } else {
                TaskAlarmScheduler.cancel(appContext, task.id)
            }
        }
    }

    fun deleteTask(task: ScheduledTaskEntity) {
        viewModelScope.launch {
            TaskAlarmScheduler.cancel(appContext, task.id)
            repository.deleteTask(task.id)
        }
    }

    fun runTaskNow(task: ScheduledTaskEntity) {
        viewModelScope.launch {
            val msg = when (task.actionType) {
                "OPEN_APP" -> deviceController.launchAppByName(task.payload)
                "FLASHLIGHT" -> deviceController.setTorch(true).getOrElse { "Torch unavailable." }
                "RINGER_MODE" -> deviceController.setRingerMode(task.payload.ifBlank { "SILENT" })
                    .getOrElse { "Could not change ringer mode." }
                else -> "Reminder: ${task.payload.ifBlank { task.title }}"
            }
            repository.addLog("Ran \"${task.title}\": $msg", isUser = false, actionLabel = "TASK")
            _uiBanner.value = msg
            voiceManager.speak(msg, settings.value.voiceLanguage, settings.value.speechRate, settings.value.ttsEnabled)
        }
    }

    fun addMemory(text: String) {
        val clean = text.trim()
        if (clean.length < 3) return
        if (PrivacyRedactor.isPureSecretStatement(clean)) {
            _uiBanner.value = "Security ke liye passwords, OTPs ya PINs save nahi kiye jaate."
            return
        }
        val saved = com.example.core.agent.MemoryAndHabitEngine.rememberFact(clean, category = "FACT")
        if (saved != null) {
            _uiBanner.value = "Memory saved: ${saved.text.take(60)}"
            viewModelScope.launch {
                repository.addLog("Saved memory: ${saved.text}", isUser = false, actionLabel = "MEMORY")
            }
        }
    }

    fun editMemory(id: String, newText: String) {
        val clean = newText.trim()
        if (clean.length < 3) return
        if (PrivacyRedactor.isPureSecretStatement(clean)) {
            _uiBanner.value = "Security ke liye passwords, OTPs ya PINs save nahi kiye jaate."
            return
        }
        val updated = com.example.core.agent.MemoryAndHabitEngine.updateFact(id, clean)
        if (updated != null) {
            _uiBanner.value = "Memory updated."
        }
    }

    fun deleteMemory(id: String) {
        com.example.core.agent.MemoryAndHabitEngine.deleteFact(id)
    }

    fun clearMemories() {
        com.example.core.agent.MemoryAndHabitEngine.clearAll(clearHabits = false)
        _uiBanner.value = "Saved memories cleared."
    }

    fun runRoutine(routine: com.example.core.agent.LearnedRoutine) {
        viewModelScope.launch {
            val firstMsg = deviceController.openAppWithLiveCursor(routine.firstApp)
            delay(1400L)
            val secondMsg = deviceController.openAppWithLiveCursor(routine.secondApp)
            val summary = "Routine ${routine.label} ran: $firstMsg → $secondMsg"
            repository.addLog(summary, isUser = false, actionLabel = "ROUTINE")
            _uiBanner.value = "${routine.firstApp} → ${routine.secondApp} started."
            voiceManager.speak(
                "${routine.firstApp} ke baad ${routine.secondApp} khol raha hoon.",
                settings.value.voiceLanguage,
                settings.value.speechRate,
                settings.value.ttsEnabled,
            )
        }
    }

    fun triggerMorningBriefing() {
        viewModelScope.launch {
            val msg = deviceController.buildMorningBriefing()
            repository.addLog(msg, isUser = false, actionLabel = "BRIEFING")
            _uiBanner.value = msg
            voiceManager.speak(msg, settings.value.voiceLanguage, settings.value.speechRate, settings.value.ttsEnabled)
        }
    }

    fun setAppProtected(packageName: String, protected: Boolean) {
        viewModelScope.launch {
            repository.setAppProtected(packageName, protected)
        }
    }

    fun setVoiceLanguage(language: VoiceLanguage) {
        viewModelScope.launch { settingsRepository.setVoiceLanguage(language) }
    }

    fun setActiveEngine(engine: ParserEngine) {
        viewModelScope.launch { settingsRepository.setActiveEngine(engine) }
    }

    fun setSttEngine(engine: SttEnginePreset) {
        viewModelScope.launch { settingsRepository.setSttEngine(engine) }
    }

    fun setActionMode(mode: ActionModePreset) {
        viewModelScope.launch { settingsRepository.setActionMode(mode) }
    }

    fun setTtsEngine(engine: TtsEnginePreset) {
        viewModelScope.launch { settingsRepository.setTtsEngine(engine) }
    }

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTtsEnabled(enabled) }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch { settingsRepository.setSpeechRate(rate) }
    }

    fun testTtsVoice() {
        val s = settings.value
        val sample = HindiSpeechFormatter.testSampleText(s.voiceLanguage)
        val openAiKey = if (s.ttsEngine == TtsEnginePreset.OPENAI_TTS) {
            SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.OPENAI))
        } else ""
        val geminiKey = if (s.ttsEngine == TtsEnginePreset.GEMINI_MALE_TTS) {
            SecureKeyStore.decrypt(s.encryptedKeyFor(LlmProviderPreset.GEMINI))
        } else ""
        voiceManager.speak(
            text = sample,
            language = s.voiceLanguage,
            rate = s.speechRate,
            enabled = true,
            ttsEngine = s.ttsEngine,
            openAiApiKey = openAiKey,
            geminiApiKey = geminiKey,
        )
    }

    fun setBankingGuard(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBankingGuardEnabled(enabled) }
    }

    fun setRedactSensitive(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setRedactSensitiveEnabled(enabled) }
    }

    fun setPauseMicInProtected(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setPauseMicInProtected(enabled) }
    }

    fun setHideOrbInProtected(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setHideOrbInProtected(enabled) }
    }

    fun setConfirmRisky(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setConfirmRiskyActions(enabled) }
    }

    fun setCursorBubbleEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setCursorBubbleEnabled(enabled) }
    }

    fun setContinuousListeningEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setContinuousListeningEnabled(enabled) }
    }

    fun cancelAgent() {
        AutonomousAgent.cancel()
        voiceManager.stopSpeaking()
    }

    fun clearAgentPlan() {
        AutonomousAgent.clearPlan()
    }

    fun saveLlmProviderConfig(
        provider: LlmProviderPreset,
        baseUrl: String,
        modelId: String,
        plainApiKey: String?,
    ) {
        viewModelScope.launch {
            val cleanUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl }
            val cleanModel = modelId.trim().ifBlank { provider.defaultModel }
            val updateKey = plainApiKey != null
            val encrypted = when {
                provider == LlmProviderPreset.LOCAL_ONLY -> ""
                plainApiKey == null -> settings.value.encryptedKeyFor(provider)
                plainApiKey.isBlank() -> ""
                else -> SecureKeyStore.encrypt(plainApiKey.trim())
            }
            settingsRepository.setLlmProviderConfig(
                provider = provider,
                baseUrl = cleanUrl,
                modelId = cleanModel,
                encryptedApiKey = encrypted,
                updateKeyInMap = updateKey,
            )
            if (provider != LlmProviderPreset.LOCAL_ONLY) {
                settingsRepository.setActionMode(ActionModePreset.CLOUD_ONLY)
            }
            _llmTestStatus.value = if (provider == LlmProviderPreset.LOCAL_ONLY) {
                "Switched to On-Device mode (100% private)."
            } else {
                "Active Online AI: ${provider.label} ($cleanModel) — Vision + Autonomous Agent ready!"
            }
        }
    }

    fun clearLlmApiKey(provider: LlmProviderPreset) {
        viewModelScope.launch {
            settingsRepository.clearApiKeyForProvider(provider)
            _llmTestStatus.value = "Cleared saved API key for ${provider.label}."
        }
    }

    fun testLlmProviderConnection(
        provider: LlmProviderPreset,
        baseUrl: String,
        modelId: String,
        plainApiKey: String?,
    ) {
        viewModelScope.launch {
            _llmTestStatus.value = "Testing connection to ${provider.label}…"
            val cleanUrl = baseUrl.trim().ifBlank { provider.defaultBaseUrl }
            val cleanModel = modelId.trim().ifBlank { provider.defaultModel }
            val encrypted = if (plainApiKey.isNullOrBlank()) {
                settings.value.encryptedKeyFor(provider)
            } else {
                SecureKeyStore.encrypt(plainApiKey.trim())
            }
            val updatedKeysMap = settings.value.encryptedApiKeysMap.toMutableMap().apply {
                if (encrypted.isNotBlank()) put(provider.id, encrypted)
            }
            val updatedModelsMap = settings.value.providerModelsMap.toMutableMap().apply {
                put(provider.id, cleanModel)
            }
            val updatedUrlsMap = settings.value.providerBaseUrlsMap.toMutableMap().apply {
                put(provider.id, cleanUrl)
            }
            val candidate = settings.value.copy(
                llmProvider = provider,
                llmBaseUrl = cleanUrl,
                llmModelId = cleanModel,
                encryptedApiKey = encrypted,
                encryptedApiKeysMap = updatedKeysMap,
                providerModelsMap = updatedModelsMap,
                providerBaseUrlsMap = updatedUrlsMap,
            )
            val res = RemoteLlmClient.testConnection(candidate)
            _llmTestStatus.value = res.fold(
                onSuccess = { it },
                onFailure = { "Failed: ${it.localizedMessage ?: "check URL/key/network"}" },
            )
        }
    }

    fun fetchLiveModels(
        provider: LlmProviderPreset,
        baseUrl: String,
        plainApiKey: String?,
    ) {
        if (_fetchingRemoteModels.value) return
        viewModelScope.launch {
            _fetchingRemoteModels.value = true
            _llmTestStatus.value = "Fetching latest live models from ${provider.label}…"
            val effectiveKey = plainApiKey?.trim()?.takeIf { it.isNotBlank() }
                ?: SecureKeyStore.decrypt(settings.value.encryptedKeyFor(provider))
            val res = RemoteLlmClient.fetchAvailableModels(provider, baseUrl, effectiveKey)
            res.fold(
                onSuccess = { models ->
                    _fetchedRemoteModels.value = _fetchedRemoteModels.value.toMutableMap().apply {
                        put(provider.id, models)
                    }
                    _llmTestStatus.value = "Loaded ${models.size} live models from ${provider.label}!"
                },
                onFailure = { err ->
                    _llmTestStatus.value = "Failed: ${err.localizedMessage ?: "could not fetch live models"}"
                },
            )
            _fetchingRemoteModels.value = false
        }
    }

    fun clearLlmTestStatus() {
        _llmTestStatus.value = null
    }

    fun updateHfQuery(query: String) {
        _hfQuery.value = query
    }

    fun searchHuggingFace(query: String = _hfQuery.value) {
        val clean = query.trim().ifEmpty { "Qwen" }
        _hfQuery.value = clean
        viewModelScope.launch {
            _hfLoading.value = true
            _hfError.value = null
            val result = huggingFaceRepository.searchGgufModels(clean)
            _hfModels.value = result.models
            _hfIsLive.value = result.isLive
            _hfError.value = result.errorMessage
            _hfLoading.value = false
        }
    }

    fun openHuggingFaceModel(repoId: String) {
        val safeUrl = "https://huggingface.co/${repoId.trim()}"
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }.onFailure {
            _uiBanner.value = "Could not open browser for $repoId."
        }
    }

    fun refreshInstalledModels() {
        viewModelScope.launch {
            _installedModels.value = localModelManager.listInstalledModels()
            _freeStorageLabel.value = LocalModelManager.formatBytes(localModelManager.getFreeStorageBytes())
        }
    }

    fun clearModelStatusMessage() {
        _modelStatusMessage.value = null
    }

    fun importLocalModel(uri: Uri) {
        if (_isImportingModel.value) return
        viewModelScope.launch {
            _isImportingModel.value = true
            _modelStatusMessage.value = "Importing model file…"
            val res = localModelManager.importFromUri(uri) { copied, total ->
                val text = if (total > 0L) {
                    "Importing ${LocalModelManager.formatBytes(copied)} / ${LocalModelManager.formatBytes(total)}…"
                } else {
                    "Importing ${LocalModelManager.formatBytes(copied)}…"
                }
                _modelStatusMessage.value = text
            }
            res.onSuccess { model ->
                settingsRepository.setActiveLocalModelPath(model.path)
                _modelStatusMessage.value = "Imported ${model.fileName} (${model.formattedSize})."
                refreshInstalledModels()
            }.onFailure { err ->
                _modelStatusMessage.value = err.localizedMessage ?: "Model import fail ho gaya."
            }
            _isImportingModel.value = false
        }
    }

    fun openRepoFiles(model: HfModelItem) {
        _selectedRepoForFiles.value = model
        _repoFiles.value = emptyList()
        _repoFilesLoading.value = true
        viewModelScope.launch {
            val res = huggingFaceRepository.listRepoGgufFiles(model.id)
            res.onSuccess { list ->
                _repoFiles.value = list
                if (list.isEmpty()) {
                    _modelStatusMessage.value = "Is repo mein direct .gguf file nahi mili."
                }
            }.onFailure { err ->
                _modelStatusMessage.value = "Files load nahi hui: ${err.localizedMessage ?: "network error"}"
            }
            _repoFilesLoading.value = false
        }
    }

    fun dismissRepoFiles() {
        _selectedRepoForFiles.value = null
        _repoFiles.value = emptyList()
        _repoFilesLoading.value = false
    }

    fun downloadRepoFile(repoId: String, file: HfRepoFile, assignRole: com.example.data.ModelRole? = null) {
        if (_downloadProgress.value != null) {
            _modelStatusMessage.value = "Ek download pehle se chal raha hai."
            return
        }
        dismissRepoFiles()
        cancelDownloadFlag = false
        viewModelScope.launch {
            _downloadProgress.value = DownloadProgress(repoId, file.fileName, 0L, file.sizeBytes)
            _modelStatusMessage.value = "Downloading ${file.fileName}…"
            val res = localModelManager.downloadFromHuggingFace(
                repoId = repoId,
                fileName = file.fileName,
                expectedBytes = file.sizeBytes,
                onProgress = { prog -> _downloadProgress.value = prog },
                isCancelled = { cancelDownloadFlag },
            )
            _downloadProgress.value = null
            res.onSuccess { model ->
                settingsRepository.setActiveLocalModelPath(model.path)
                val roleNote = when (assignRole) {
                    com.example.data.ModelRole.TALK -> {
                        settingsRepository.setTalkLocalModelPath(model.path)
                        " (assigned to Talk!)"
                    }
                    com.example.data.ModelRole.ACTION -> {
                        settingsRepository.setActionLocalModelPath(model.path)
                        " (assigned to Action!)"
                    }
                    null -> ""
                }
                _modelStatusMessage.value = "Downloaded ${model.fileName} (${model.formattedSize})$roleNote"
                refreshInstalledModels()
            }.onFailure { err ->
                _modelStatusMessage.value = err.localizedMessage ?: "Download fail ho gaya."
            }
        }
    }

    fun cancelDownload() {
        cancelDownloadFlag = true
        _modelStatusMessage.value = "Download cancel ho raha hai…"
    }

    fun downloadRecommendedModel(model: RecommendedGgufModel) {
        if (_downloadProgress.value != null) {
            _modelStatusMessage.value = "Ek download pehle se chal raha hai."
            return
        }
        viewModelScope.launch {
            _modelStatusMessage.value = "Checking latest ${model.title} GGUF on Hugging Face…"
            val resolvedFile = huggingFaceRepository.listRepoGgufFiles(model.repoId).getOrNull()?.let { files ->
                files.firstOrNull { it.fileName.equals(model.fileName, ignoreCase = true) }
                    ?: files.firstOrNull { it.fileName.contains("Q4_K_M", ignoreCase = true) }
                    ?: files.firstOrNull { it.fileName.contains("Q4_K_S", ignoreCase = true) }
                    ?: files.firstOrNull { it.fileName.contains("Q4_0", ignoreCase = true) }
            } ?: HfRepoFile(fileName = model.fileName, sizeBytes = model.sizeBytes)
            downloadRepoFile(
                repoId = model.repoId,
                file = resolvedFile,
                assignRole = model.role,
            )
        }
    }

    fun assignTalkModel(model: InstalledLocalModel) {
        viewModelScope.launch {
            val issue = model.compatibilityIssue
                ?: LocalModelManager.getStandaloneModelIssue(model.fileName, model.sizeBytes)
            if (issue != null) {
                _modelStatusMessage.value = issue
                return@launch
            }
            settingsRepository.setTalkLocalModelPath(model.path)
            settingsRepository.setActiveLocalModelPath(model.path)
            _modelStatusMessage.value = "Talk model set: ${model.shortName} (Hindi/Hinglish/English)"
        }
    }

    fun assignActionModel(model: InstalledLocalModel) {
        viewModelScope.launch {
            val issue = model.compatibilityIssue
                ?: LocalModelManager.getStandaloneModelIssue(model.fileName, model.sizeBytes)
            if (issue != null) {
                _modelStatusMessage.value = issue
                return@launch
            }
            settingsRepository.setActionLocalModelPath(model.path)
            if (settings.value.activeLocalModelPath.isBlank()) {
                settingsRepository.setActiveLocalModelPath(model.path)
            }
            _modelStatusMessage.value = "Action model set: ${model.shortName} (Phone Control)"
        }
    }

    fun clearTalkModel() {
        viewModelScope.launch {
            settingsRepository.setTalkLocalModelPath("")
            _modelStatusMessage.value = "Talk slot cleared — auto fallback active."
        }
    }

    fun clearActionModel() {
        viewModelScope.launch {
            settingsRepository.setActionLocalModelPath("")
            _modelStatusMessage.value = "Action slot cleared — auto fallback active."
        }
    }

    fun selectActiveLocalModel(path: String) {
        viewModelScope.launch {
            settingsRepository.setActiveLocalModelPath(path)
            val model = _installedModels.value.firstOrNull { it.path == path }
            if (model != null) {
                loadLocalModel(model)
            }
        }
    }

    fun loadLocalModel(model: InstalledLocalModel) {
        viewModelScope.launch {
            val issue = model.compatibilityIssue
                ?: LocalModelManager.getStandaloneModelIssue(model.fileName, model.sizeBytes)
            if (issue != null) {
                _modelStatusMessage.value = issue
                return@launch
            }
            settingsRepository.setActiveLocalModelPath(model.path)
            _modelStatusMessage.value = "Loading ${model.shortName} into RAM…"
            val res = LocalLlmEngine.loadModel(model.path, model.shortName)
            res.onSuccess { msg ->
                _modelStatusMessage.value = msg
            }.onFailure { err ->
                _modelStatusMessage.value = err.localizedMessage ?: "Model load failed."
            }
        }
    }

    fun unloadLocalModel() {
        viewModelScope.launch {
            LocalLlmEngine.unloadModel()
            _modelStatusMessage.value = "Local AI unloaded — RAM freed."
        }
    }

    fun deleteLocalModel(model: InstalledLocalModel) {
        viewModelScope.launch {
            if (LocalLlmEngine.activeModelPath == model.path) {
                LocalLlmEngine.unloadModel()
            }
            val ok = localModelManager.deleteModel(model.path)
            if (ok) {
                if (settings.value.activeLocalModelPath == model.path) {
                    settingsRepository.setActiveLocalModelPath("")
                }
                if (settings.value.talkLocalModelPath == model.path) {
                    settingsRepository.setTalkLocalModelPath("")
                }
                if (settings.value.actionLocalModelPath == model.path) {
                    settingsRepository.setActionLocalModelPath("")
                }
                _modelStatusMessage.value = "Deleted ${model.fileName}."
                refreshInstalledModels()
            } else {
                _modelStatusMessage.value = "Could not delete ${model.fileName}."
            }
        }
    }

    fun openHindiVoicePackInstaller() {
        runCatching {
            val intent = Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }.onFailure {
            runCatching {
                val fallback = Intent("com.android.settings.TTS_SETTINGS").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(fallback)
            }.onFailure {
                _uiBanner.value = "Phone Settings → Language → Text-to-Speech se Hindi voice install karein."
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch { repository.clearLogs() }
    }

    fun handleIncomingTaskIntent(actionType: String?, payload: String?) {
        if (actionType.isNullOrBlank() || payload.isNullOrBlank()) return
        when (actionType) {
            "OPEN_APP" -> deviceController.launchAppByName(payload)
            "FLASHLIGHT" -> deviceController.setTorch(true)
            "RINGER_MODE" -> deviceController.setRingerMode(payload)
        }
    }

    override fun onCleared() {
        super.onCleared()
        deviceController.stopMonitoring()
        voiceManager.release()
    }
}
