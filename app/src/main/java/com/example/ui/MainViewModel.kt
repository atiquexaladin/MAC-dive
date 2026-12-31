package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.automation.TaskAlarmScheduler
import com.example.core.CommandParser
import com.example.core.DeviceController
import com.example.core.DeviceHardwareSnapshot
import com.example.core.GuardRuntimeState
import com.example.core.HinglishAssistantBrain
import com.example.core.ParsedCommand
import com.example.core.PrivacyRedactor
import kotlinx.coroutines.delay
import com.example.data.HfModelItem
import com.example.data.HuggingFaceRepository
import com.example.data.MacDiveRepository
import com.example.data.local.CommandLogEntity
import com.example.data.local.MacDiveDatabase
import com.example.data.local.MacDiveSettings
import com.example.data.local.ParserEngine
import com.example.data.local.ProtectedAppEntity
import com.example.data.local.ScheduledTaskEntity
import com.example.data.local.SettingsRepository
import com.example.data.local.VoiceLanguage
import com.example.service.FloatingOrbService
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
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = MacDiveRepository(MacDiveDatabase.getInstance(appContext))
    private val settingsRepository = SettingsRepository(appContext)
    private val huggingFaceRepository = HuggingFaceRepository()
    val deviceController = DeviceController(appContext)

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

    val hardware: StateFlow<DeviceHardwareSnapshot> = deviceController.snapshot
    val voiceState: StateFlow<VoiceUiState> = voiceManager.state
    val activeProtectedPackage: StateFlow<String?> = GuardRuntimeState.activeProtectedPackage
    val orbRunning: StateFlow<Boolean> = GuardRuntimeState.orbServiceRunning

    init {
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
        if (tab == MacDiveTab.MODELS && _hfModels.value.isEmpty() && !_hfLoading.value) {
            searchHuggingFace(_hfQuery.value)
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
        voiceManager.startListening(currentSettings.voiceLanguage)
    }

    fun stopVoiceListening() {
        voiceManager.stopListening()
    }

    fun submitTypedCommand() {
        val text = _commandInput.value.trim()
        if (text.isEmpty()) return
        _commandInput.value = ""
        executeCommand(text)
    }

    fun executeCommand(rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        val currentSettings = settings.value
        val displayUserText = if (currentSettings.redactSensitiveEnabled) {
            PrivacyRedactor.redact(trimmed)
        } else {
            trimmed
        }

        viewModelScope.launch {
            repository.addLog(displayUserText, isUser = true)
            val steps = HinglishAssistantBrain.splitChainedSteps(trimmed, currentSettings.activeEngine)
            steps.forEachIndexed { idx, step ->
                val parsed = CommandParser.parse(
                    raw = step,
                    engine = currentSettings.activeEngine,
                    bankingGuardEnabled = currentSettings.bankingGuardEnabled,
                )
                handleParsedCommand(parsed, currentSettings)
                if (idx < steps.lastIndex) {
                    delay(if (parsed is ParsedCommand.OpenApp) 1300L else 750L)
                }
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
                label = if (conv != null) s.activeEngine.shortLabel.uppercase(Locale.ROOT) else "TIP"
                conv ?: "Ye samajh nahi aaya — try karo: \"YouTube kholo aur funny cats search karo\", \"click Search\", \"scroll down\", \"25 + 48\", ya \"screen pe kya hai\"."
            }
        }

        val safeReply = if (s.redactSensitiveEnabled) PrivacyRedactor.redact(reply) else reply
        repository.addLog(safeReply, isUser = false, isBlocked = blocked, actionLabel = label)
        voiceManager.speak(safeReply, s.voiceLanguage, s.speechRate, s.ttsEnabled)
    }

    fun confirmPendingAction() {
        val pending = _pendingConfirmation.value ?: return
        _pendingConfirmation.value = null
        val msg = when (pending) {
            is PendingConfirmation.DialCall -> deviceController.openDialer(pending.target)
            is PendingConfirmation.SendSms -> deviceController.composeSms(pending.recipient, pending.body)
        }
        viewModelScope.launch {
            repository.addLog(msg, isUser = false, actionLabel = "CONFIRMED")
            voiceManager.speak(msg, settings.value.voiceLanguage, settings.value.speechRate, settings.value.ttsEnabled)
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

    fun setTtsEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setTtsEnabled(enabled) }
    }

    fun setSpeechRate(rate: Float) {
        viewModelScope.launch { settingsRepository.setSpeechRate(rate) }
    }

    fun testTtsVoice() {
        val s = settings.value
        val sample = when (s.voiceLanguage) {
            VoiceLanguage.HINDI -> "नमस्ते, मैं मैकडाइव हूँ। आपकी आवाज़ से फोन कंट्रोल करने के लिए तैयार हूँ।"
            VoiceLanguage.AUTO_HINGLISH -> "MACdive ready hai. Boliye, kaunsa app kholna hai ya kaunsa task set karun?"
            else -> "MACdive is ready for hands-free voice control."
        }
        voiceManager.speak(sample, s.voiceLanguage, s.speechRate, enabled = true)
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
