package com.example.core

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.SpeechRecognizer
import com.example.service.MacDiveAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class DeviceHardwareSnapshot(
    val torchOn: Boolean = false,
    val hasTorch: Boolean = false,
    val batteryPercent: Int = 0,
    val isCharging: Boolean = false,
    val wifiConnected: Boolean = false,
    val networkLabel: String = "Offline",
    val ringerModeLabel: String = "Normal",
    val totalRamGb: Float = 0f,
    val availableRamGb: Float = 0f,
    val speechAvailable: Boolean = false,
    val onDeviceSpeechAvailable: Boolean = false,
    val aiCoreInstalled: Boolean = false,
    val canDrawOverlays: Boolean = false,
    val hasDndPolicyAccess: Boolean = false,
    val installedAppCount: Int = 0,
)

class DeviceController(private val context: Context) {

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    private var torchCameraId: String? = null
    private val _snapshot = MutableStateFlow(DeviceHardwareSnapshot())
    val snapshot: StateFlow<DeviceHardwareSnapshot> = _snapshot.asStateFlow()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) {
                _snapshot.value = _snapshot.value.copy(torchOn = enabled)
            }
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            _snapshot.value = _snapshot.value.copy(batteryPercent = pct, isCharging = charging)
        }
    }

    init {
        torchCameraId = findTorchCameraId()
        refreshSnapshot()
    }

    fun startMonitoring() {
        if (registered) return
        registered = true
        try {
            cameraManager?.registerTorchCallback(torchCallback, mainHandler)
        } catch (_: Exception) { }
        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(batteryReceiver, filter)
            }
        } catch (_: Exception) { }
        refreshSnapshot()
    }

    fun stopMonitoring() {
        if (!registered) return
        registered = false
        try {
            cameraManager?.unregisterTorchCallback(torchCallback)
        } catch (_: Exception) { }
        try {
            context.unregisterReceiver(batteryReceiver)
        } catch (_: Exception) { }
    }

    fun refreshSnapshot() {
        val battery = readBatterySnapshot()
        val (wifi, netLabel) = readNetworkSnapshot()
        val (totalGb, availGb) = readRamSnapshot()
        val ringer = when (audioManager?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> "Silent"
            AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
            else -> "Normal"
        }
        val appsCount = try {
            getLaunchableApps().size
        } catch (_: Exception) {
            0
        }
        val onDeviceSpeech = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        val hasAiCore = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo("com.google.android.aicore", PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo("com.google.android.aicore", 0)
            }
            true
        }.getOrDefault(false)
        _snapshot.value = _snapshot.value.copy(
            hasTorch = torchCameraId != null,
            batteryPercent = battery.first,
            isCharging = battery.second,
            wifiConnected = wifi,
            networkLabel = netLabel,
            ringerModeLabel = ringer,
            totalRamGb = totalGb,
            availableRamGb = availGb,
            speechAvailable = SpeechRecognizer.isRecognitionAvailable(context) || onDeviceSpeech,
            onDeviceSpeechAvailable = onDeviceSpeech,
            aiCoreInstalled = hasAiCore,
            canDrawOverlays = Settings.canDrawOverlays(context),
            hasDndPolicyAccess = notificationManager?.isNotificationPolicyAccessGranted == true,
            installedAppCount = appsCount,
        )
    }

    fun launchSystemAssistant(): String {
        val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND)
        if (openIntentSafe(voiceIntent)) return "Phone ke built-in AI assistant ko open kar diya."
        val assistIntent = Intent(Intent.ACTION_ASSIST)
        if (openIntentSafe(assistIntent)) return "System assistant open kar diya."
        return "Is phone par default voice assistant available nahi mila."
    }

    private fun findTorchCameraId(): String? {
        return try {
            cameraManager?.cameraIdList?.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cameraManager?.cameraIdList?.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBatterySnapshot(): Pair<Int, Boolean> {
        return try {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        } catch (_: Exception) {
            0 to false
        }
    }

    private fun readNetworkSnapshot(): Pair<Boolean, String> {
        return try {
            val network = connectivityManager?.activeNetwork ?: return false to "Offline"
            val caps = connectivityManager.getNetworkCapabilities(network) ?: return false to "Offline"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true to "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> false to "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true to "Ethernet"
                else -> false to "Connected"
            }
        } catch (_: Exception) {
            false to "Unknown"
        }
    }

    private fun readRamSnapshot(): Pair<Float, Float> {
        return try {
            val info = ActivityManager.MemoryInfo()
            activityManager?.getMemoryInfo(info)
            val total = info.totalMem / (1024f * 1024f * 1024f)
            val avail = info.availMem / (1024f * 1024f * 1024f)
            total to avail
        } catch (_: Exception) {
            0f to 0f
        }
    }

    fun setTorch(enable: Boolean): Result<String> {
        val id = torchCameraId ?: return Result.failure(IllegalStateException("No flashlight hardware found on this device."))
        return try {
            cameraManager?.setTorchMode(id, enable)
            _snapshot.value = _snapshot.value.copy(torchOn = enable)
            Result.success(if (enable) "Torch turned ON." else "Torch turned OFF.")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun toggleTorch(): Result<String> = setTorch(!_snapshot.value.torchOn)

    fun setRingerMode(mode: String): Result<String> {
        val am = audioManager ?: return Result.failure(IllegalStateException("Audio service unavailable."))
        return try {
            when (mode.uppercase(Locale.ROOT)) {
                "SILENT" -> {
                    if (notificationManager?.isNotificationPolicyAccessGranted != true) {
                        openIntentSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        return Result.success("Grant Do Not Disturb access in Settings to enable Silent mode.")
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_SILENT
                    refreshSnapshot()
                    Result.success("Ringer set to Silent mode.")
                }
                "VIBRATE" -> {
                    am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
                    refreshSnapshot()
                    Result.success("Ringer set to Vibrate mode.")
                }
                else -> {
                    if (am.ringerMode == AudioManager.RINGER_MODE_SILENT &&
                        notificationManager?.isNotificationPolicyAccessGranted != true
                    ) {
                        openIntentSafe(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                        return Result.success("Grant Do Not Disturb access in Settings to unmute Silent mode.")
                    }
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                    refreshSnapshot()
                    Result.success("Ringer set to Normal mode.")
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun adjustVolume(direction: String): String {
        val am = audioManager ?: return "Audio control unavailable."
        return when (direction) {
            "UP" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                val pct = ((am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f) /
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).toInt()
                "Volume raised to $pct%."
            }
            "DOWN" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                val pct = ((am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f) /
                    am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)).toInt()
                "Volume lowered to $pct%."
            }
            "MUTE" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                "Media muted."
            }
            "MAX" -> {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
                "Media volume set to maximum."
            }
            else -> "Volume adjusted."
        }
    }

    fun getLaunchableApps(): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolveInfos.mapNotNull { info ->
            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) null else label to pkg
        }.distinctBy { it.second }.sortedBy { it.first.lowercase(Locale.ROOT) }
    }

    /**
     * Real mouse-style app opening:
     * 1. Looks for the app icon already visible on screen — if found, glides cursor & clicks it!
     * 2. Otherwise returns to Home screen, scans launcher pages (swiping up to 2 pages with cursor trail),
     *    highlights the app icon, moves the pointer over it, ripples & taps it to launch.
     * 3. Falls back cleanly to direct PackageManager launch if the icon is tucked inside a folder or hidden.
     */
    suspend fun openAppWithLiveCursor(rawQuery: String): String {
        val cleanQuery = HinglishTransliterator.toHinglish(rawQuery).trim()
        if (cleanQuery.isEmpty()) return "Bolo kaunsa app kholna hai."

        val service = MacDiveAccessibilityService.instance
        if (service != null && !service.isGuardBlocking()) {
            // 1. Check current screen first (instant mouse click if user is already on Home / Drawer)
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Finding $cleanQuery…"))
            if (service.findAndClickVisibleAppIcon(cleanQuery)) {
                delay(420L)
                return "${cleanQuery.replaceFirstChar { it.titlecase(Locale.ROOT) }} icon pe click kar diya!"
            }

            // 2. Navigate to Home screen and scan launcher pages like a human using a mouse
            val curPkg = service.getCurrentPackage()
            val alreadyHome = curPkg.contains("launcher", ignoreCase = true) ||
                curPkg.contains("home", ignoreCase = true) ||
                curPkg.contains("trebuchet", ignoreCase = true)
            if (!alreadyHome) {
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Going Home…"))
                service.performVoiceGlobalAction("HOME")
                delay(620L)
                if (service.findAndClickVisibleAppIcon(cleanQuery)) {
                    delay(420L)
                    return "${cleanQuery.replaceFirstChar { it.titlecase(Locale.ROOT) }} mil gaya — click karke khol raha hoon!"
                }
            }

            // 3. Swipe across up to 2 launcher pages with visible cursor swipe trail to spot the icon
            repeat(2) {
                if (!service.isGuardBlocking()) {
                    service.scrollOrSwipe("LEFT")
                    delay(680L)
                    if (service.findAndClickVisibleAppIcon(cleanQuery)) {
                        delay(420L)
                        return "${cleanQuery.replaceFirstChar { it.titlecase(Locale.ROOT) }} icon mil gaya — click kar diya!"
                    }
                }
            }
        }

        // 4. Reliable fallback if icon wasn't on those launcher pages or Accessibility is off
        return launchAppByName(cleanQuery)
    }

    fun launchAppByName(rawQuery: String): String {
        val query = HinglishTransliterator.toHinglish(rawQuery).trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return "Bolo kaunsa app kholna hai."

        // Common Hinglish / short aliases
        val aliasPackages = mapOf(
            "youtube" to listOf("com.google.android.youtube"),
            "yt" to listOf("com.google.android.youtube"),
            "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
            "insta" to listOf("com.instagram.android"),
            "instagram" to listOf("com.instagram.android"),
            "chrome" to listOf("com.android.chrome"),
            "browser" to listOf("com.android.chrome"),
            "maps" to listOf("com.google.android.apps.maps"),
            "map" to listOf("com.google.android.apps.maps"),
            "gmail" to listOf("com.google.android.gm"),
            "mail" to listOf("com.google.android.gm"),
            "email" to listOf("com.google.android.gm"),
            "play store" to listOf("com.android.vending"),
            "playstore" to listOf("com.android.vending"),
            "spotify" to listOf("com.spotify.music"),
            "telegram" to listOf("org.telegram.messenger"),
            "facebook" to listOf("com.facebook.katana"),
            "fb" to listOf("com.facebook.katana"),
            "twitter" to listOf("com.twitter.android"),
            "x" to listOf("com.twitter.android"),
            "netflix" to listOf("com.netflix.mediaclient"),
            "settings" to listOf("com.android.settings"),
            "setting" to listOf("com.android.settings"),
            "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
            "calendar" to listOf("com.google.android.calendar", "com.android.calendar"),
            "calculator" to listOf("com.google.android.calculator", "com.android.calculator2"),
            "calc" to listOf("com.google.android.calculator", "com.android.calculator2"),
            "camera" to listOf("com.android.camera", "com.google.android.GoogleCamera"),
            "photos" to listOf("com.google.android.apps.photos"),
            "gallery" to listOf("com.google.android.apps.photos"),
            "messages" to listOf("com.google.android.apps.messaging"),
            "sms" to listOf("com.google.android.apps.messaging"),
            "phone" to listOf("com.google.android.dialer"),
            "dialer" to listOf("com.google.android.dialer"),
        )

        if (query == "settings" || query == "setting") {
            return if (openIntentSafe(Intent(Settings.ACTION_SETTINGS))) {
                "Opening Android Settings."
            } else {
                "Could not open Settings."
            }
        }

        val pm = context.packageManager
        // 1. Check alias exact package
        val candidatePackages = aliasPackages.entries
            .firstOrNull { query == it.key || query.contains(it.key) }
            ?.value
            .orEmpty()
        for (pkg in candidatePackages) {
            val launch = pm.getLaunchIntentForPackage(pkg)
            if (launch != null && openIntentSafe(launch)) {
                return "Opening ${rawQuery.trim().replaceFirstChar { it.titlecase(Locale.ROOT) }}."
            }
        }

        // 2. Fallback to special system intents for camera / gallery / dialer / messages
        when {
            query.contains("camera") || query.contains("camra") -> {
                if (openIntentSafe(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) {
                    return "Opening Camera."
                }
            }
            query.contains("phone") || query.contains("dialer") -> {
                if (openIntentSafe(Intent(Intent.ACTION_DIAL))) {
                    return "Opening Dialer."
                }
            }
        }

        // 3. Dynamic fuzzy match across installed launcher apps
        val apps = getLaunchableApps()
        val exact = apps.firstOrNull { it.first.equals(query, ignoreCase = true) }
            ?: apps.firstOrNull { it.first.lowercase(Locale.ROOT).contains(query) }
            ?: apps.firstOrNull { query.contains(it.first.lowercase(Locale.ROOT)) }
        if (exact != null) {
            val launch = pm.getLaunchIntentForPackage(exact.second)
            if (launch != null && openIntentSafe(launch)) {
                return "${exact.first} khol raha hoon."
            }
        }

        return "\"$rawQuery\" phone mein install nahi mila."
    }

    fun startTimer(seconds: Int, label: String = "MACdive Timer"): String {
        val safeSec = seconds.coerceAtLeast(1)
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, safeSec)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        return if (openIntentSafe(intent)) {
            val display = when {
                safeSec >= 3600 -> "${safeSec / 3600}h ${(safeSec % 3600) / 60}m"
                safeSec >= 60 -> "${safeSec / 60} min" + if (safeSec % 60 > 0) " ${safeSec % 60}s" else ""
                else -> "${safeSec}s"
            }
            "Timer set for $display on Clock app."
        } else {
            "Clock app not available for setting a timer."
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String = "MACdive Alarm"): String {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, h)
            putExtra(AlarmClock.EXTRA_MINUTES, m)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        }
        val formatted = "%02d:%02d".format(h, m)
        return if (openIntentSafe(intent)) {
            "Alarm set for $formatted on Clock app."
        } else {
            "Clock app not available for setting an alarm."
        }
    }

    fun openDialer(numberOrEmpty: String): String {
        val clean = numberOrEmpty.filter { it.isDigit() || it == '+' }
        val intent = if (clean.isNotEmpty()) {
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))
        } else {
            Intent(Intent.ACTION_DIAL)
        }
        return if (openIntentSafe(intent)) {
            if (clean.isNotEmpty()) "Opening dialer for $clean." else "Opening phone dialer."
        } else {
            "Phone dialer is unavailable on this device."
        }
    }

    fun composeSms(recipient: String, body: String): String {
        val clean = recipient.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$clean")).apply {
            if (body.isNotBlank()) putExtra("sms_body", body)
        }
        return if (openIntentSafe(intent)) {
            "Opening SMS composer — confirm before sending."
        } else {
            "SMS app not available on this device."
        }
    }

    fun searchWeb(query: String): String {
        val encoded = Uri.encode(query.trim())
        val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$encoded"))
        return if (openIntentSafe(webIntent)) {
            "Searching Google for \"$query\"."
        } else {
            "No browser available to open search."
        }
    }

    fun searchYouTube(query: String): String {
        val encoded = Uri.encode(query.trim())
        val ytAppIntent = Intent(Intent.ACTION_SEARCH).apply {
            setPackage("com.google.android.youtube")
            putExtra("query", query.trim())
        }
        if (openIntentSafe(ytAppIntent)) {
            return "Searching YouTube for \"$query\"."
        }
        val ytWeb = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$encoded"))
        return if (openIntentSafe(ytWeb)) {
            "Opening YouTube results for \"$query\"."
        } else {
            "Could not launch YouTube search."
        }
    }

    fun navigateMaps(destination: String): String {
        val encoded = Uri.encode(destination.trim())
        val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded"))
        if (openIntentSafe(geoIntent)) {
            return "Opening Maps for \"$destination\"."
        }
        val webMaps = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=$encoded"))
        return if (openIntentSafe(webMaps)) {
            "Opening Maps in browser for \"$destination\"."
        } else {
            "No maps or browser app found."
        }
    }

    fun openSettingsScreen(target: String): String {
        val intent = when (target.uppercase(Locale.ROOT)) {
            "WIFI" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_WIFI)
            } else {
                Intent(Settings.ACTION_WIFI_SETTINGS)
            }
            "BLUETOOTH" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "AIRPLANE" -> Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "DISPLAY" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "SOUND" -> Intent(Settings.ACTION_SOUND_SETTINGS)
            "LOCATION" -> Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            "BATTERY" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "ACCESSIBILITY" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "OVERLAY" -> Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}"),
            )
            "DND" -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "HOTSPOT", "DATA" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else {
                Intent(Settings.ACTION_WIRELESS_SETTINGS)
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }
        val label = target.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
        return if (openIntentSafe(intent)) {
            "Opening $label settings."
        } else {
            openIntentSafe(Intent(Settings.ACTION_SETTINGS))
            "Opening Android Settings."
        }
    }

    fun adjustBrightness(direction: String): String {
        if (!Settings.System.canWrite(context)) {
            openIntentSafe(
                Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
            )
            return "Grant 'Modify system settings' permission to adjust screen brightness."
        }
        return runCatching {
            val cr = context.contentResolver
            val current = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
            val next = when (direction.uppercase(Locale.ROOT)) {
                "MAX", "FULL" -> 255
                "LOW", "MIN" -> 20
                "UP" -> (current + 45).coerceAtMost(255)
                "DOWN" -> (current - 45).coerceAtLeast(15)
                else -> direction.toIntOrNull()?.let { ((it.coerceIn(5, 100)) * 255) / 100 } ?: current
            }
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, next)
            val pct = (next * 100) / 255
            "Brightness set to $pct%."
        }.getOrElse {
            "Could not change brightness on this device."
        }
    }

    fun controlMedia(action: String): String {
        val am = audioManager ?: return "Media control unavailable."
        val keyCode = when (action.uppercase(Locale.ROOT)) {
            "NEXT" -> android.view.KeyEvent.KEYCODE_MEDIA_NEXT
            "PREVIOUS", "PREV" -> android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "PLAY" -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY
            "PAUSE" -> android.view.KeyEvent.KEYCODE_MEDIA_PAUSE
            "STOP" -> android.view.KeyEvent.KEYCODE_MEDIA_STOP
            else -> android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        val now = android.os.SystemClock.uptimeMillis()
        val down = android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0)
        val up = android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0)
        am.dispatchMediaKeyEvent(down)
        am.dispatchMediaKeyEvent(up)
        return when (action.uppercase(Locale.ROOT)) {
            "NEXT" -> "Skipped to next track."
            "PREVIOUS", "PREV" -> "Playing previous track."
            "PAUSE" -> "Media paused."
            "PLAY" -> "Media resumed."
            "STOP" -> "Media stopped."
            else -> "Toggled media play/pause."
        }
    }

    fun composeWhatsApp(recipientOrEmpty: String, message: String): String {
        val cleanNumber = recipientOrEmpty.filter { it.isDigit() }
        val encodedMsg = Uri.encode(message.trim())
        val uri = if (cleanNumber.length >= 10) {
            val intl = if (cleanNumber.length == 10) "91$cleanNumber" else cleanNumber
            Uri.parse("https://api.whatsapp.com/send?phone=$intl&text=$encodedMsg")
        } else {
            Uri.parse("whatsapp://send?text=$encodedMsg")
        }
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.whatsapp")
        }
        if (openIntentSafe(intent)) {
            return if (message.isNotBlank()) "Opening WhatsApp with message ready — confirm & tap Send." else "Opening WhatsApp."
        }
        val fallback = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message.trim())
            setPackage("com.whatsapp")
        }
        return if (openIntentSafe(fallback)) {
            "Opening WhatsApp share — pick contact and send."
        } else {
            "WhatsApp is not installed on this device."
        }
    }

    fun clickScreenNodeId(nodeId: Int): Boolean {
        val service = MacDiveAccessibilityService.instance ?: return false
        return service.clickByNodeId(nodeId)
    }

    fun clickScreenTextResult(target: String): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to tap \"$target\" on any app."
        return service.clickByQueryResult(target)
    }

    fun captureScreenPrompt(maxElements: Int = 36): String {
        val service = MacDiveAccessibilityService.instance ?: return ""
        return service.captureScreenSnapshot(maxElements).toPromptText(maxElements)
    }

    fun getForegroundPackage(): String {
        val service = MacDiveAccessibilityService.instance ?: return GuardRuntimeState.foregroundPackage.value
        return service.getCurrentPackage()
    }

    fun clickScreenText(target: String): String {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings to tap \"$target\" on any app."
        }
        return service.clickByQuery(target)
    }

    fun typeOnScreen(text: String, submit: Boolean, targetNodeId: Int? = null): String {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings to type on any app."
        }
        return service.typeText(text, submit, targetNodeId)
    }

    fun scrollScreen(direction: String): String {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings to scroll any app."
        }
        return service.scrollOrSwipe(direction)
    }

    fun readScreen(): String {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings to read screen buttons."
        }
        return service.readVisibleScreen()
    }

    fun runCursorDemo(): String {
        val service = MacDiveAccessibilityService.instance
        if (service != null) return service.runCursorDemo()
        if (!Settings.canDrawOverlays(context)) {
            openSettingsScreen("OVERLAY")
            return "Grant 'Display over other apps' permission to show the live glowing cursor."
        }
        com.example.service.FloatingOrbService.start(context)
        val dm = context.resources.displayMetrics
        CursorAgentBus.emit(CursorAgentEvent.MoveAndTap(dm.widthPixels * 0.5f, dm.heightPixels * 0.45f, "Cursor live"))
        return "Live cursor started on screen."
    }

    fun performAccessibilityAction(actionName: String): String {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings for hands-free $actionName."
        }
        val ok = service.performVoiceGlobalAction(actionName)
        return if (ok) {
            when (actionName.uppercase(Locale.ROOT)) {
                "SCREENSHOT" -> "Screenshot captured."
                "HOME" -> "Returning to Home screen."
                "BACK" -> "Navigating Back."
                "RECENTS" -> "Opening recent apps."
                "NOTIFICATIONS" -> "Opening notification shade."
                "QUICK_SETTINGS" -> "Opening Quick Settings."
                "LOCK" -> "Locking screen."
                "POWER" -> "Opening power menu."
                else -> "Action executed."
            }
        } else {
            "This Android version doesn't allow the $actionName action."
        }
    }

    fun openIntentSafe(intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun isAccessibilityServiceEnabled(): Boolean {
        val expected = ComponentName(context, MacDiveAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return GuardRuntimeState.accessibilityConnected.value
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) } ||
            GuardRuntimeState.accessibilityConnected.value
    }
}
