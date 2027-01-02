package com.example.core

import android.app.ActivityManager
import android.app.DownloadManager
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
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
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
    val totalStorageGb: Float = 0f,
    val availableStorageGb: Float = 0f,
    val usedStorageGb: Float = 0f,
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
        PhoneMapStore.init(context)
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
        val (totalStorage, availStorage) = readStorageSnapshot()
        val usedStorage = (totalStorage - availStorage).coerceAtLeast(0f)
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
            totalStorageGb = totalStorage,
            availableStorageGb = availStorage,
            usedStorageGb = usedStorage,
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

    private fun readStorageSnapshot(): Pair<Float, Float> {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val total = stat.totalBytes / (1024f * 1024f * 1024f)
            val avail = stat.availableBytes / (1024f * 1024f * 1024f)
            total to avail
        } catch (_: Exception) {
            0f to 0f
        }
    }

    fun getRamReport(replyLang: ReplyLanguage = ReplyLanguage.HINGLISH): String {
        refreshSnapshot()
        val snap = _snapshot.value
        if (snap.totalRamGb <= 0f) {
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "अभी RAM की जानकारी नहीं मिल पाई।"
                ReplyLanguage.ENGLISH -> "Couldn't read RAM details right now."
                ReplyLanguage.HINGLISH -> "Abhi RAM details read nahi ho paayi."
            }
        }
        val avail = String.format(Locale.US, "%.1f", snap.availableRamGb)
        val total = String.format(Locale.US, "%.1f", snap.totalRamGb)
        val used = String.format(Locale.US, "%.1f", (snap.totalRamGb - snap.availableRamGb).coerceAtLeast(0f))
        return when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> "आपके फोन में कुल $total GB RAM है, जिसमें से अभी $avail GB खाली है और $used GB इस्तेमाल हो रही है।"
            ReplyLanguage.ENGLISH -> "Your phone has $total GB of RAM — $avail GB is free right now ($used GB in use)."
            ReplyLanguage.HINGLISH -> "Phone mein total $total GB RAM hai — abhi $avail GB free hai aur $used GB use ho rahi hai."
        }
    }

    fun getStorageReport(replyLang: ReplyLanguage = ReplyLanguage.HINGLISH): String {
        refreshSnapshot()
        val snap = _snapshot.value
        if (snap.totalStorageGb <= 0f) {
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "अभी Storage की जानकारी नहीं मिल पाई।"
                ReplyLanguage.ENGLISH -> "Couldn't read storage details right now."
                ReplyLanguage.HINGLISH -> "Abhi storage details read nahi ho paayi."
            }
        }
        val avail = String.format(Locale.US, "%.1f", snap.availableStorageGb)
        val total = String.format(Locale.US, "%.1f", snap.totalStorageGb)
        val used = String.format(Locale.US, "%.1f", snap.usedStorageGb)
        val pctFree = ((snap.availableStorageGb / snap.totalStorageGb) * 100f).toInt().coerceIn(0, 100)
        return when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> "आपके फोन की कुल स्टोरेज $total GB में से अभी $avail GB ($pctFree%) खाली है और $used GB भरी हुई है।"
            ReplyLanguage.ENGLISH -> "Out of $total GB storage, $avail GB ($pctFree%) is free right now ($used GB used)."
            ReplyLanguage.HINGLISH -> "Total $total GB storage mein se abhi $avail GB ($pctFree%) khali hai aur $used GB use ho chuki hai."
        }
    }

    fun getDeviceInfoReport(replyLang: ReplyLanguage = ReplyLanguage.HINGLISH): String {
        refreshSnapshot()
        val snap = _snapshot.value
        val model = "${Build.MANUFACTURER.replaceFirstChar { it.titlecase(Locale.ROOT) }} ${Build.MODEL}"
        val androidVer = Build.VERSION.RELEASE
        val ram = String.format(Locale.US, "%.1f/%.1f GB", snap.availableRamGb, snap.totalRamGb)
        val stor = String.format(Locale.US, "%.1f/%.1f GB", snap.availableStorageGb, snap.totalStorageGb)
        return when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> "$model (Android $androidVer): बैटरी ${snap.batteryPercent}%, RAM खाली $ram, स्टोरेज खाली $stor, नेटवर्क ${snap.networkLabel}।"
            ReplyLanguage.ENGLISH -> "$model (Android $androidVer): Battery ${snap.batteryPercent}%, RAM free $ram, Storage free $stor, Network ${snap.networkLabel}."
            ReplyLanguage.HINGLISH -> "$model (Android $androidVer): Battery ${snap.batteryPercent}%, RAM free $ram, Storage free $stor, Network ${snap.networkLabel}."
        }
    }

    /**
     * Opens Downloads or the zero-permission Android Storage Access Framework document picker.
     */
    fun openRecentDownloads(query: String = "", replyLang: ReplyLanguage = ReplyLanguage.HINGLISH): String {
        val downloadsIntent = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
        val openedDownloads = openIntentSafe(downloadsIntent)
        if (openedDownloads) {
            val hint = query.trim()
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI ->
                    if (hint.isNotEmpty()) "Downloads खोल दिया है — वहाँ \"$hint\" फाइल देख सकते हैं।" else "Downloads फोल्डर खोल दिया है।"
                ReplyLanguage.ENGLISH ->
                    if (hint.isNotEmpty()) "Opened Downloads so you can find \"$hint\"." else "Opened your Downloads folder."
                ReplyLanguage.HINGLISH ->
                    if (hint.isNotEmpty()) "Downloads khol diya hai — wahan \"$hint\" file check kar lo." else "Downloads folder khol diya hai."
            }
        }
        val safIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        if (openIntentSafe(safIntent)) {
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> "फाइल चुनने के लिए Android Files (SAF) खोल दिया है।"
                ReplyLanguage.ENGLISH -> "Opened the Android file picker so you can browse your files."
                ReplyLanguage.HINGLISH -> "Files browse karne ke liye Android file picker (SAF) khol diya hai."
            }
        }
        return when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> "इस फोन पर Downloads या File Manager ऐप नहीं मिला।"
            ReplyLanguage.ENGLISH -> "No Downloads or File Manager app was found on this device."
            ReplyLanguage.HINGLISH -> "Is phone par Downloads ya File Manager app nahi mila."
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

    private fun getDefaultHomeLauncherPackage(): String? {
        return runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(homeIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            info?.activityInfo?.packageName
        }.getOrNull()
    }

    private data class ResolvedApp(val label: String, val packageName: String)

    private val exactAliasPackages = linkedMapOf(
        "youtube studio" to listOf("com.google.android.apps.youtube.creator"),
        "yt studio" to listOf("com.google.android.apps.youtube.creator"),
        "youtube music" to listOf("com.google.android.apps.youtube.music"),
        "yt music" to listOf("com.google.android.apps.youtube.music"),
        "youtube kids" to listOf("com.google.android.apps.youtube.kids"),
        "youtube" to listOf("com.google.android.youtube"),
        "you tube" to listOf("com.google.android.youtube"),
        "yt" to listOf("com.google.android.youtube"),
        "google maps" to listOf("com.google.android.apps.maps"),
        "google photos" to listOf("com.google.android.apps.photos"),
        "google drive" to listOf("com.google.android.apps.docs"),
        "google chrome" to listOf("com.android.chrome"),
        "google meet" to listOf("com.google.android.apps.tachyon"),
        "google files" to listOf("com.google.android.apps.nbu.files"),
        "google" to listOf("com.google.android.googlequicksearchbox"),
        "whatsapp business" to listOf("com.whatsapp.w4b"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "wp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "instagram" to listOf("com.instagram.android"),
        "insta" to listOf("com.instagram.android"),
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
        "calculator" to listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator", "com.sec.android.app.popupcalculator"),
        "calc" to listOf("com.google.android.calculator", "com.android.calculator2", "com.miui.calculator", "com.sec.android.app.popupcalculator"),
        "camera" to listOf("com.android.camera", "com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.android.camera2"),
        "photos" to listOf("com.google.android.apps.photos"),
        "gallery" to listOf("com.google.android.apps.photos", "com.miui.gallery", "com.sec.android.gallery3d"),
        "messages" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "sms" to listOf("com.google.android.apps.messaging", "com.samsung.android.messaging"),
        "phone" to listOf("com.google.android.dialer", "com.samsung.android.dialer"),
        "dialer" to listOf("com.google.android.dialer", "com.samsung.android.dialer"),
        "bgmi" to listOf("com.pubg.imobile"),
        "battlegrounds mobile india" to listOf("com.pubg.imobile"),
        "pubg" to listOf("com.tencent.ig", "com.pubg.imobile"),
        "capcut" to listOf("com.lemon.lvoverseas"),
        "free fire" to listOf("com.dts.freefireth", "com.dts.freefiremax"),
        "vn" to listOf("com.frontrow.vlog"),
        "kinemaster" to listOf("com.nexstreaming.app.kinemasterfree"),
        "picsart" to listOf("com.picsart.studio"),
        "snapseed" to listOf("com.niksoftware.snapseed"),
        "meesho" to listOf("com.meesho.supply"),
        "flipkart" to listOf("com.flipkart.android"),
        "amazon" to listOf("in.amazon.mShop.android.shopping"),
    )

    private fun resolveTargetApp(rawQuery: String): ResolvedApp? {
        val query = HinglishTransliterator.toHinglish(rawQuery)
            .lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .removeSuffix(" app")
            .trim()
        if (query.isEmpty()) return null

        val pm = context.packageManager
        // 1. Exact alias key match first (longest specific keys checked first, e.g. "youtube studio" before "youtube")
        exactAliasPackages[query]?.let { pkgs ->
            for (pkg in pkgs) {
                if (pm.getLaunchIntentForPackage(pkg) != null) {
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrElse { query.replaceFirstChar { it.titlecase(Locale.ROOT) } }
                    return ResolvedApp(label = label, packageName = pkg)
                }
            }
        }

        val apps = getLaunchableApps()
        // 2. Exact installed label match
        apps.firstOrNull {
            it.first.lowercase(Locale.ROOT).replace(Regex("""\s+"""), " ").trim() == query
        }?.let { return ResolvedApp(it.first, it.second) }

        // 3. Word-boundary alias match (multi-char keys only — never match single letter "x" inside "mx player"!)
        val wordAlias = exactAliasPackages.entries.firstOrNull { (k, _) ->
            k.length >= 2 && Regex("""(?i)\b${Regex.escape(k)}\b""").containsMatchIn(query)
        }
        if (wordAlias != null) {
            for (pkg in wordAlias.value) {
                if (pm.getLaunchIntentForPackage(pkg) != null) {
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrElse { wordAlias.key.replaceFirstChar { it.titlecase(Locale.ROOT) } }
                    return ResolvedApp(label = label, packageName = pkg)
                }
            }
        }

        // 4. Strict prefix/token match on installed launcher apps (avoid picking "YouTube Studio" for "YouTube"
        //    and avoid picking "Google Photos" for "Google")
        val disallowedSuffixes = setOf("studio", "music", "kids", "tv", "photos", "maps", "drive", "docs", "meet", "pay")
        val candidate = apps.firstOrNull { (label, _) ->
            val l = label.lowercase(Locale.ROOT).trim()
            if (l.startsWith("$query ")) {
                val remainder = l.removePrefix("$query ").trim().substringBefore(" ")
                remainder !in disallowedSuffixes
            } else {
                false
            }
        } ?: apps.firstOrNull { (label, _) ->
            val tokens = label.lowercase(Locale.ROOT).split(Regex("""\s+"""))
            query.length >= 4 && tokens.contains(query) &&
                tokens.none { it in disallowedSuffixes && !query.contains(it) }
        }
        return candidate?.let { ResolvedApp(it.first, it.second) }
    }

    /**
     * Guided spatial scan of the user's Home launcher pages:
     * Goes to Home page 0, records every visible icon & dock item with coordinates, then advances
     * rightward one page at a time until the page fingerprint stops changing (zero endless loops).
     */
    suspend fun scanAndMapPhoneScreens(): String {
        val service = MacDiveAccessibilityService.instance
            ?: return "Pehle Accessibility (MACdive Control) permission ON karein — phir phone scan hoga."
        if (service.isGuardBlocking()) {
            return "Protected banking/UPI app open hai — scan paused."
        }
        val defaultHomePkg = getDefaultHomeLauncherPackage()
        PhoneMapStore.setScanning(true)
        CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(true))
        return try {
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Scanning Home…"))
            service.performVoiceGlobalAction("HOME")
            delay(620L)
            if (!service.isLikelyHomeLauncher(defaultHomePkg)) {
                return "Home screen detect nahi hua — ek baar Home button dabakar retry karein."
            }

            var pagesScanned = 0
            val seenFingerprints = mutableSetOf<String>()

            for (page in 0..4) {
                if (service.isGuardBlocking()) break
                val icons = service.scanVisibleLauncherIcons()
                val fp = service.getVisiblePageFingerprint()
                if (page > 0 && (fp.isEmpty() || fp in seenFingerprints)) {
                    // Reached the end of Home screen pages — stop cleanly!
                    break
                }
                if (fp.isNotEmpty()) seenFingerprints.add(fp)
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Mapping page ${page + 1} (${icons.size} icons)…"))
                PhoneMapStore.recordPageSnapshot(
                    pageIndex = page,
                    items = icons,
                    markFullScan = true,
                    pagesCount = page + 1,
                )
                pagesScanned = page + 1

                if (page < 4) {
                    service.scrollOrSwipe("LEFT")
                    delay(680L)
                    if (!service.isLikelyHomeLauncher(defaultHomePkg)) break
                }
            }

            // Return smoothly to Home page 0
            service.performVoiceGlobalAction("HOME")
            delay(420L)
            val totalApps = PhoneMapStore.summary.value.totalApps
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Mapped $totalApps apps!"))
            "Phone scan complete! $totalApps apps ($pagesScanned pages) yaad kar liye — ab seedha mouse cursor wahan jaake click karega."
        } finally {
            PhoneMapStore.setScanning(false)
            CursorAgentBus.emit(CursorAgentEvent.AgentBorderActive(false))
        }
    }

    /**
     * Memory-guided computer-mouse app opening:
     * 1. Resolves the exact target app & package first (so "YouTube" never opens "YT Studio").
     * 2. Checks PhoneMapStore to see which exact Home page / dock / folder holds the icon.
     * 3. Navigates straight to that page (fingerprint-guarded — zero endless random swiping!),
     *    opens the folder if mapped, highlights the exact icon, glides the glowing cursor over it,
     *    ripples & clicks it.
     * 4. Learns every page it visits so next time navigation is instant muscle memory!
     * 5. Cleanly launches the exact package if hidden in an unmapped folder or app drawer.
     */
    suspend fun openAppWithLiveCursor(rawQuery: String): String {
        val cleanQuery = HinglishTransliterator.toHinglish(rawQuery).trim()
        if (cleanQuery.isEmpty()) return "Bolo kaunsa app kholna hai."

        val lower = cleanQuery.lowercase(Locale.ROOT)
        if (lower == "settings" || lower == "setting") {
            return if (openIntentSafe(Intent(Settings.ACTION_SETTINGS))) {
                "Settings khol raha hoon."
            } else {
                "Settings open nahi ho paya."
            }
        }

        val resolved = resolveTargetApp(cleanQuery)
        val service = MacDiveAccessibilityService.instance
        val defaultHomePkg = getDefaultHomeLauncherPackage()

        if (resolved != null && service != null && !service.isGuardBlocking()) {
            // A) If already on Home launcher or app drawer and the exact icon is right here — click immediately!
            if (service.isLikelyHomeLauncher(defaultHomePkg)) {
                val visibleIcons = service.scanVisibleLauncherIcons()
                if (visibleIcons.isNotEmpty()) {
                    PhoneMapStore.recordPageSnapshot(pageIndex = 0, items = visibleIcons)
                }
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Clicking ${resolved.label}…"))
                if (service.findAndClickVisibleAppIcon(cleanQuery, resolved.label)) {
                    delay(380L)
                    com.example.core.agent.MemoryAndHabitEngine.recordAppLaunch(resolved.label)
                    return "${resolved.label} icon pe click kar diya!"
                }
            }

            // B) Check persistent PhoneMapStore for exact learned page/folder!
            val remembered = PhoneMapStore.findLocation(cleanQuery, resolved.label)
            CursorAgentBus.emit(CursorAgentEvent.HudStatus("Going Home for ${resolved.label}…"))
            service.performVoiceGlobalAction("HOME")
            delay(560L)

            if (!service.isGuardBlocking() && service.isLikelyHomeLauncher(defaultHomePkg)) {
                val page0Icons = service.scanVisibleLauncherIcons()
                if (page0Icons.isNotEmpty()) {
                    PhoneMapStore.recordPageSnapshot(pageIndex = 0, items = page0Icons)
                }
                // Quick check on Page 0 / Dock first
                if (service.findAndClickVisibleAppIcon(cleanQuery, resolved.label)) {
                    delay(380L)
                    com.example.core.agent.MemoryAndHabitEngine.recordAppLaunch(resolved.label)
                    return "${resolved.label} Home pe mil gaya — click kar diya!"
                }

                // Navigate straight to remembered page (if known & > 0)
                if (remembered != null && remembered.pageIndex > 0) {
                    val targetPage = remembered.pageIndex.coerceAtMost(4)
                    var lastFp = service.getVisiblePageFingerprint()
                    for (step in 1..targetPage) {
                        if (service.isGuardBlocking()) break
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Page ${step + 1} for ${resolved.label}…"))
                        service.scrollOrSwipe("LEFT")
                        delay(640L)
                        if (!service.isLikelyHomeLauncher(defaultHomePkg)) break
                        val curFp = service.getVisiblePageFingerprint()
                        if (curFp.isEmpty() || curFp == lastFp) break
                        lastFp = curFp
                        PhoneMapStore.recordPageSnapshot(pageIndex = step, items = service.scanVisibleLauncherIcons())
                    }
                    if (!remembered.folderName.isNullOrBlank()) {
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Opening ${remembered.folderName}…"))
                        if (service.findAndClickVisibleFolder(remembered.folderName)) {
                            delay(460L)
                        }
                    }
                    if (service.findAndClickVisibleAppIcon(cleanQuery, resolved.label)) {
                        delay(380L)
                        com.example.core.agent.MemoryAndHabitEngine.recordAppLaunch(resolved.label)
                        return "${resolved.label} icon mil gaya — click kar diya!"
                    }
                } else {
                    // C) Not mapped yet — smart fingerprint-guarded scan (learns pages as it goes, stops at last page!)
                    val seenFp = mutableSetOf<String>()
                    service.getVisiblePageFingerprint().takeIf { it.isNotEmpty() }?.let { seenFp.add(it) }
                    for (page in 1..3) {
                        if (service.isGuardBlocking()) break
                        CursorAgentBus.emit(CursorAgentEvent.HudStatus("Scanning page ${page + 1}…"))
                        service.scrollOrSwipe("LEFT")
                        delay(640L)
                        if (!service.isLikelyHomeLauncher(defaultHomePkg)) break
                        val curFp = service.getVisiblePageFingerprint()
                        if (curFp.isEmpty() || curFp in seenFp) break
                        seenFp.add(curFp)
                        PhoneMapStore.recordPageSnapshot(pageIndex = page, items = service.scanVisibleLauncherIcons())
                        if (service.findAndClickVisibleAppIcon(cleanQuery, resolved.label)) {
                            delay(380L)
                            com.example.core.agent.MemoryAndHabitEngine.recordAppLaunch(resolved.label)
                            return "${resolved.label} page ${page + 1} pe mil gaya — yaad kar liya aur click kar diya!"
                        }
                    }
                }
            }
        }

        // D) Direct exact launch fallback (guarantees YouTube opens YouTube, Google opens Google!)
        if (resolved != null) {
            val launch = context.packageManager.getLaunchIntentForPackage(resolved.packageName)
            if (launch != null && openIntentSafe(launch)) {
                CursorAgentBus.emit(CursorAgentEvent.HudStatus("Opening ${resolved.label}…"))
                com.example.core.agent.MemoryAndHabitEngine.recordAppLaunch(resolved.label)
                return "${resolved.label} khol raha hoon."
            }
        }

        // System intent fallbacks for Camera / Phone
        return launchAppByName(cleanQuery)
    }

    fun launchAppByName(rawQuery: String): String {
        val query = HinglishTransliterator.toHinglish(rawQuery).trim().lowercase(Locale.ROOT)
        if (query.isEmpty()) return "Bolo kaunsa app kholna hai."

        if (query == "settings" || query == "setting") {
            return if (openIntentSafe(Intent(Settings.ACTION_SETTINGS))) {
                "Settings khol raha hoon."
            } else {
                "Settings open nahi ho paya."
            }
        }

        val resolved = resolveTargetApp(rawQuery)
        if (resolved != null) {
            val launch = context.packageManager.getLaunchIntentForPackage(resolved.packageName)
            if (launch != null && openIntentSafe(launch)) {
                return "${resolved.label} khol raha hoon."
            }
        }

        when {
            query.contains("camera") || query.contains("camra") -> {
                if (openIntentSafe(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))) {
                    return "Camera khol raha hoon."
                }
            }
            query.contains("phone") || query.contains("dialer") -> {
                if (openIntentSafe(Intent(Intent.ACTION_DIAL))) {
                    return "Dialer khol raha hoon."
                }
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

    private fun normalizeClickTarget(raw: String): String {
        return HinglishTransliterator.toHinglish(raw)
            .replace(Regex("""(?i)\b(nyu|niyu|nu)\b"""), "new")
            .replace(Regex("""(?i)\b(kaipakat|kaip\s+kat|kap\s+kat|kapkat)\b"""), "capcut")
            .replace(Regex("""(?i)\b(bijiema+i+e*|bijiemai|bijiyemai)\b"""), "bgmi")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun clickScreenTextResult(target: String): Pair<Boolean, String> {
        val clean = normalizeClickTarget(target)
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to tap \"$clean\" on any app."
        return service.clickByQueryResult(clean)
    }

    fun captureScreenPrompt(maxElements: Int = 36): String {
        val service = MacDiveAccessibilityService.instance ?: return ""
        return service.captureScreenSnapshot(maxElements).toPromptText(maxElements)
    }

    suspend fun captureScreenshotForVision(): String? {
        val service = MacDiveAccessibilityService.instance ?: return null
        return service.captureScreenshotBase64(maxWidth = 720, jpegQuality = 62)
    }

    fun captureScreenSignature(): com.example.core.agent.ScreenSignature {
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            return com.example.core.agent.ScreenSignature(
                packageName = GuardRuntimeState.foregroundPackage.value,
                fingerprint = "",
                elementCount = 0,
                isLoading = false,
            )
        }
        return service.captureScreenSnapshot(40).toSignature()
    }

    fun captureContextRefs(): List<com.example.core.agent.ContextElementRef> {
        val service = MacDiveAccessibilityService.instance ?: return emptyList()
        return service.captureScreenSnapshot(40).toContextRefs()
    }

    fun moveCursorRelative(dx: Float, dy: Float): String {
        val service = MacDiveAccessibilityService.instance
            ?: return "Enable MACdive Voice Control in Accessibility settings to move the cursor."
        return service.moveCursorRelative(dx, dy)
    }

    fun hoverCursorOnTarget(query: String, spatialHint: String? = null): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to target elements."
        return service.hoverCursorOnElement(normalizeClickTarget(query), spatialHint)
    }

    fun clickCurrentCursor(): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to click."
        return service.clickAtCurrentCursor()
    }

    fun doubleTapCurrentCursor(): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to double tap."
        return service.doubleTapAtCurrentCursor()
    }

    fun longPressCurrentCursor(): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to long press."
        return service.longPressAtCurrentCursor()
    }

    fun clickDisambiguated(query: String, spatialHint: String? = null, roleHint: String? = null): Pair<Boolean, String> {
        val service = MacDiveAccessibilityService.instance
            ?: return false to "Enable MACdive Voice Control in Accessibility settings to tap buttons."
        return when (val res = service.findElementWithDisambiguation(normalizeClickTarget(query), spatialHint, roleHint)) {
            is com.example.service.DisambiguatedTarget.Single -> {
                val ok = service.clickByNodeId(res.element.id)
                ok to if (ok) "Tapping \"${res.element.label}\"." else "Could not tap \"${res.element.label}\"."
            }
            is com.example.service.DisambiguatedTarget.Ambiguous -> {
                val opts = res.candidates.take(3).joinToString(", ") { "\"${it.label}\"" }
                false to "Kaunse button pe click karun? Options: $opts"
            }
            com.example.service.DisambiguatedTarget.NotFound -> {
                false to if (query.isNotBlank()) "Screen par \"$query\" nahi mila." else "Is jagah koi matching button nahi mila."
            }
        }
    }

    fun getForegroundPackage(): String {
        val service = MacDiveAccessibilityService.instance ?: return GuardRuntimeState.foregroundPackage.value
        return service.getCurrentPackage()
    }

    fun clickScreenText(target: String): String {
        val clean = normalizeClickTarget(target)
        val service = MacDiveAccessibilityService.instance
        if (service == null) {
            openSettingsScreen("ACCESSIBILITY")
            return "Enable MACdive Voice Control in Accessibility settings to tap \"$clean\" on any app."
        }
        return service.clickByQuery(clean)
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

    /**
     * Opens a pre-filled Android Calendar event screen (requires ZERO runtime Calendar permission).
     */
    fun createCalendarEvent(title: String, description: String = ""): String {
        val cleanTitle = title.trim().ifBlank { "MACdive Event" }
        val startMs = System.currentTimeMillis() + 60 * 60_000L
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = android.provider.CalendarContract.Events.CONTENT_URI
            putExtra(android.provider.CalendarContract.Events.TITLE, cleanTitle)
            if (description.isNotBlank()) {
                putExtra(android.provider.CalendarContract.Events.DESCRIPTION, description)
            }
            putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
            putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, startMs + 60 * 60_000L)
        }
        return if (openIntentSafe(intent)) {
            "Calendar mein \"$cleanTitle\" event open kar diya — bas Save dabao!"
        } else {
            "Is phone par Calendar app nahi mila."
        }
    }

    /**
     * Extracts visible screen text from Accessibility (with automatic banking/sensitive guard)
     * and persists a clean note inside Tier 2 Long-Term Memory.
     */
    fun saveCurrentScreenNote(): String {
        if (GuardRuntimeState.bankingGuardEnabled && GuardRuntimeState.activeProtectedPackage.value != null) {
            return "Blocked: protected banking/UPI app screen save nahi kiya ja sakta."
        }
        val service = MacDiveAccessibilityService.instance
            ?: return "Screen note save karne ke liye Accessibility Service enable karein."
        val snap = service.captureScreenSnapshot(20)
        val rawSummary = snap.elements
            .map { it.label }
            .filter { it.length >= 2 }
            .distinct()
            .take(10)
            .joinToString(" • ")
            .take(240)
        if (rawSummary.isBlank()) {
            return "Is screen par save karne layak text nahi mila."
        }
        val entry = com.example.core.agent.MemoryAndHabitEngine.rememberFact(
            rawText = "[${snap.packageName.substringAfterLast('.')}] $rawSummary",
            category = "SCREEN_NOTE",
        )
        return if (entry != null) {
            "Screen note save ho gaya: \"${entry.text.take(90)}\""
        } else {
            "Screen note save nahi ho paya."
        }
    }

    /**
     * Generates a crisp live Morning / Daily Briefing from real phone status, saved memories,
     * and learned routines (zero fake data).
     */
    fun buildMorningBriefing(): String {
        refreshSnapshot()
        val snap = _snapshot.value
        val timeFmt = java.text.SimpleDateFormat("EEEE, dd MMM • hh:mm a", Locale.getDefault()).format(java.util.Date())
        val memCount = com.example.core.agent.MemoryAndHabitEngine.memories.value.size
        val topRoutine = com.example.core.agent.MemoryAndHabitEngine.routines.value.firstOrNull()
        val routineLine = if (topRoutine != null) {
            " Top habit: ${topRoutine.label} (${topRoutine.timeHint})."
        } else {
            ""
        }
        val memLine = if (memCount > 0) " $memCount saved memory notes ready hain." else ""
        return "Aaj ka brief: $timeFmt. Battery ${snap.batteryPercent}%${if (snap.isCharging) " (charging)" else ""}.$memLine$routineLine Bolo aaj kya kaam start karein?"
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
