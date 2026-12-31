package com.example.core

import com.example.data.local.ParserEngine
import java.util.Locale

sealed interface ParsedCommand {
    data class Blocked(val reason: String) : ParsedCommand
    data class Torch(val on: Boolean) : ParsedCommand
    data class OpenSettings(val target: String) : ParsedCommand
    data object BatteryStatus : ParsedCommand
    data object TimeAndDate : ParsedCommand
    data class RingerMode(val mode: String) : ParsedCommand
    data class Volume(val direction: String) : ParsedCommand
    data class SetTimer(val seconds: Int, val label: String) : ParsedCommand
    data class SetAlarm(val hour: Int, val minute: Int, val label: String) : ParsedCommand
    data class ScheduleTask(
        val title: String,
        val hour: Int,
        val minute: Int,
        val repeatMode: String,
        val actionType: String,
        val payload: String,
    ) : ParsedCommand
    data class Call(val target: String) : ParsedCommand
    data class Sms(val recipient: String, val message: String) : ParsedCommand
    data class SearchYouTube(val query: String) : ParsedCommand
    data class SearchWeb(val query: String) : ParsedCommand
    data class Navigate(val destination: String) : ParsedCommand
    data class OpenApp(val appName: String) : ParsedCommand
    data class ClickScreen(val target: String) : ParsedCommand
    data class TypeOnScreen(val text: String, val submit: Boolean = false) : ParsedCommand
    data class ScrollScreen(val direction: String) : ParsedCommand
    data object ReadScreen : ParsedCommand
    data object CursorDemo : ParsedCommand
    data object OpenSystemAssistant : ParsedCommand
    data class AccessibilityGlobal(val action: String) : ParsedCommand
    data class ToggleOrb(val enable: Boolean) : ParsedCommand
    data class Help(val message: String) : ParsedCommand
    data class Unknown(val raw: String) : ParsedCommand
}

object CommandParser {

    fun parse(
        raw: String,
        engine: ParserEngine,
        bankingGuardEnabled: Boolean,
    ): ParsedCommand {
        val text = raw.trim()
        val lower = text.lowercase(Locale.ROOT)
        if (text.isEmpty()) return ParsedCommand.Unknown(text)

        // 1. Banking & Payment Safety Guard ALWAYS runs first when enabled
        if (bankingGuardEnabled && PrivacyRedactor.isRiskyBankingCommand(text)) {
            return ParsedCommand.Blocked(
                "Blocked: banking, UPI payments, OTP, and PIN actions are disabled for your safety."
            )
        }

        // 2. Help / What can you do
        if (lower == "help" || lower.contains("kya kar sakte") || lower.contains("commands")) {
            return ParsedCommand.Help(
                "Try: \"click Search\", \"type funny cats\", \"scroll down\", \"next reel\", \"screen pe kya hai\", \"cursor test\", \"phone ai\", \"YouTube kholo\", or \"screenshot\"."
            )
        }

        // 2a. Hand off to phone's built-in AI Assistant (Gemini / Google Assistant / System Voice)
        if (lower.contains("phone ai") || lower.contains("system ai") || lower.contains("ask ai") ||
            lower.contains("ask gemini") || lower.contains("open gemini") || lower.contains("system assistant")
        ) {
            return ParsedCommand.OpenSystemAssistant
        }

        // 2b. Live Cursor Demo / Test
        if (lower.contains("cursor test") || lower.contains("pointer dikhao") || lower.contains("test cursor") || lower.contains("cursor dikhao")) {
            return ParsedCommand.CursorDemo
        }

        // 2c. Screen reading ("screen pe kya hai", "read screen", "buttons batao")
        if (lower.contains("screen pe kya") || lower.contains("what is on screen") || lower.contains("what's on screen") ||
            lower.contains("read screen") || lower.contains("buttons batao") || lower.contains("kya dikh raha")
        ) {
            return ParsedCommand.ReadScreen
        }

        // 2d. Scroll & Swipe ("scroll down", "neeche jao", "upar scroll karo", "next reel", "swipe left")
        when {
            lower.contains("next reel") || lower.contains("next video") || lower.contains("agla video") || lower.contains("agla reel") ->
                return ParsedCommand.ScrollScreen("NEXT_REEL")
            lower.contains("previous reel") || lower.contains("previous video") || lower.contains("pichla video") || lower.contains("pichla reel") ->
                return ParsedCommand.ScrollScreen("PREV_REEL")
            lower.contains("scroll down") || lower.contains("neeche scroll") || lower.contains("niche scroll") ||
                lower.contains("neeche jao") || lower.contains("niche jao") || lower == "down" || lower.contains("नीचे स्क्रॉल") ->
                return ParsedCommand.ScrollScreen("DOWN")
            lower.contains("scroll up") || lower.contains("upar scroll") || lower.contains("upar jao") ||
                lower == "up" || lower.contains("ऊपर स्क्रॉल") ->
                return ParsedCommand.ScrollScreen("UP")
            lower.contains("swipe left") || lower.contains("left swipe") || lower.contains("baaye swipe") ->
                return ParsedCommand.ScrollScreen("LEFT")
            lower.contains("swipe right") || lower.contains("right swipe") || lower.contains("daaye swipe") ->
                return ParsedCommand.ScrollScreen("RIGHT")
        }

        // 2e. Type / Write on active screen text field ("type hello", "likho funny cats", "enter ...")
        val typePrefixes = listOf("type ", "likho ", "write ", "enter ")
        for (prefix in typePrefixes) {
            if (lower.startsWith(prefix)) {
                val payload = text.substring(prefix.length).trim()
                val submit = lower.endsWith(" and search") || lower.endsWith(" and send") || lower.endsWith(" aur bhejo")
                val cleaned = payload.replace(Regex("(?i)\\s+(and search|and send|aur bhejo)$"), "").trim()
                if (cleaned.isNotEmpty()) return ParsedCommand.TypeOnScreen(cleaned, submit)
            }
        }
        if (lower.contains("mein likho") || lower.contains("me likho")) {
            val after = text.substringAfter("likho").trim()
            if (after.isNotEmpty()) return ParsedCommand.TypeOnScreen(after, submit = true)
        }

        // 2f. Tap / Click any visible button or text ("click Subscribe", "tap Search", "Like dabao")
        val clickStartRegex = Regex("(?i)^(?:click|tap|press|touch|select|hit)\\s+(?:on\\s+)?(?:the\\s+)?(.+?)(?:\\s+button)?$")
        clickStartRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotEmpty()) return ParsedCommand.ClickScreen(target)
        }
        if (lower.contains("pe click") || lower.contains("par click") || lower.contains("pe tap") || lower.contains("dabao") || lower.contains("daba do")) {
            val target = text.replace(Regex("(?i)\\b(pe|par|click|tap|karo|dabao|daba|do|button|ko|press)\\b"), "").trim()
            if (target.isNotEmpty()) return ParsedCommand.ClickScreen(target)
        }

        // 3. Floating Voice Orb / Live Cursor Mode
        if (lower.contains("cursor") || lower.contains("orb") || lower.contains("floating button") || lower.contains("bubble")) {
            val turnOff = lower.contains("off") || lower.contains("band") || lower.contains("hide") || lower.contains("stop")
            return ParsedCommand.ToggleOrb(!turnOff)
        }

        // 4. Flashlight / Torch
        if (lower.contains("torch") || lower.contains("flash") || lower.contains("light") || lower.contains("batti") || lower.contains("टॉर्च")) {
            val turnOff = lower.contains("off") || lower.contains("band") || lower.contains("bund") || lower.contains("बंद") || lower.contains("disable")
            return ParsedCommand.Torch(!turnOff)
        }

        // 5. Battery status
        if (lower.contains("battery") || lower.contains("charge") || lower.contains("बैटरी")) {
            return ParsedCommand.BatteryStatus
        }

        // 6. Date / Time
        if (lower.contains("time") || lower.contains("samay") || lower.contains("date") || lower.contains("tarikh") || lower.contains("aaj ka din") || lower.contains("समय")) {
            if (!lower.contains("timer") && !lower.contains("alarm") && !lower.contains("baje")) {
                return ParsedCommand.TimeAndDate
            }
        }

        // 7. Scheduled recurring task ("har roz 7 baje YouTube kholo", "daily 22:30 silent")
        if ((engine == ParserEngine.OPERATOR_AGENT || engine == ParserEngine.LOCAL_HINGLISH) &&
            (lower.contains("har roz") || lower.contains("daily") || lower.contains("every day") || lower.contains("rozana") || lower.contains("weekdays"))
        ) {
            val (hour, minute) = extractTime(lower) ?: (7 to 0)
            val repeatMode = if (lower.contains("weekday") || lower.contains("mon-fri")) "WEEKDAYS" else "DAILY"
            val actionType: String
            val payload: String
            when {
                lower.contains("silent") -> {
                    actionType = "RINGER_MODE"; payload = "SILENT"
                }
                lower.contains("vibrate") -> {
                    actionType = "RINGER_MODE"; payload = "VIBRATE"
                }
                lower.contains("torch") || lower.contains("flash") -> {
                    actionType = "FLASHLIGHT"; payload = "ON"
                }
                lower.contains("reminder") || lower.contains("yaad") -> {
                    actionType = "REMINDER"
                    payload = text.replace(Regex("(?i)har roz|daily|every day|rozana|weekdays|reminder|yaad dilana|\\d{1,2}(:\\d{2})?|baje|subah|shaam|raat|am|pm"), "").trim().ifEmpty { "Scheduled reminder" }
                }
                else -> {
                    actionType = "OPEN_APP"
                    payload = text.replace(Regex("(?i)har roz|daily|every day|rozana|weekdays|kholo|open|karo|\\d{1,2}(:\\d{2})?|baje|subah|shaam|raat|am|pm"), "").trim().ifEmpty { "YouTube" }
                }
            }
            val cleanTitle = payload.replaceFirstChar { it.titlecase(Locale.ROOT) }
            return ParsedCommand.ScheduleTask(
                title = cleanTitle.take(32),
                hour = hour,
                minute = minute,
                repeatMode = repeatMode,
                actionType = actionType,
                payload = payload,
            )
        }

        // 8. Timer ("5 minute timer", "timer 30 sec")
        if (lower.contains("timer") || lower.contains("टाइमर")) {
            val sec = extractDurationSeconds(lower) ?: 60
            return ParsedCommand.SetTimer(sec, "MACdive Timer")
        }

        // 9. Alarm ("alarm 7:30", "subah 6 baje alarm")
        if (lower.contains("alarm") || lower.contains("अलार्म")) {
            val (hour, minute) = extractTime(lower) ?: (7 to 0)
            return ParsedCommand.SetAlarm(hour, minute, "MACdive Alarm")
        }

        // 10. Ringer mode & Volume
        when {
            lower.contains("silent") || lower.contains("mute ring") || lower.contains("साइलेंट") ->
                return ParsedCommand.RingerMode("SILENT")
            lower.contains("vibrate") || lower.contains("वाइब्रेट") ->
                return ParsedCommand.RingerMode("VIBRATE")
            lower.contains("normal mode") || lower.contains("ring mode") || lower.contains("unmute ring") ->
                return ParsedCommand.RingerMode("NORMAL")
            lower.contains("volume max") || lower.contains("full volume") || lower.contains("awaaz full") ->
                return ParsedCommand.Volume("MAX")
            lower.contains("mute") || lower.contains("awaaz band") ->
                return ParsedCommand.Volume("MUTE")
            lower.contains("volume up") || lower.contains("awaaz badhao") || lower.contains("louder") || lower.contains("sound badhao") ->
                return ParsedCommand.Volume("UP")
            lower.contains("volume down") || lower.contains("awaaz kam") || lower.contains("quieter") || lower.contains("sound kam") ->
                return ParsedCommand.Volume("DOWN")
        }

        // 11. Accessibility global actions
        when {
            lower.contains("screenshot") || lower.contains("screen shot") || lower.contains("स्क्रीनशॉट") ->
                return ParsedCommand.AccessibilityGlobal("SCREENSHOT")
            lower.contains("go home") || lower == "home" || lower.contains("home screen") ->
                return ParsedCommand.AccessibilityGlobal("HOME")
            lower.contains("go back") || lower == "back" || lower.contains("peeche jao") ->
                return ParsedCommand.AccessibilityGlobal("BACK")
            lower.contains("recent") ->
                return ParsedCommand.AccessibilityGlobal("RECENTS")
            lower.contains("notification") && (lower.contains("open") || lower.contains("show") || lower.contains("kholo")) ->
                return ParsedCommand.AccessibilityGlobal("NOTIFICATIONS")
            lower.contains("quick setting") ->
                return ParsedCommand.AccessibilityGlobal("QUICK_SETTINGS")
            lower.contains("lock screen") || lower.contains("phone lock") || lower.contains("screen lock") ->
                return ParsedCommand.AccessibilityGlobal("LOCK")
            lower.contains("power menu") ->
                return ParsedCommand.AccessibilityGlobal("POWER")
        }

        // 12. Settings panels
        when {
            lower.contains("wifi") || lower.contains("wi-fi") || lower.contains("वाईफाई") ->
                return ParsedCommand.OpenSettings("WIFI")
            lower.contains("bluetooth") || lower.contains("ब्लूटूथ") ->
                return ParsedCommand.OpenSettings("BLUETOOTH")
            lower.contains("hotspot") || lower.contains("mobile data") || lower.contains("internet setting") ->
                return ParsedCommand.OpenSettings("HOTSPOT")
            lower.contains("airplane") || lower.contains("flight mode") ->
                return ParsedCommand.OpenSettings("AIRPLANE")
            lower.contains("brightness") || lower.contains("display setting") ->
                return ParsedCommand.OpenSettings("DISPLAY")
            lower.contains("sound setting") ->
                return ParsedCommand.OpenSettings("SOUND")
            lower.contains("location setting") || lower.contains("gps") ->
                return ParsedCommand.OpenSettings("LOCATION")
            lower.contains("accessibility") ->
                return ParsedCommand.OpenSettings("ACCESSIBILITY")
        }

        // 13. Call / Dialer
        if (lower.startsWith("call ") || lower.contains("phone lagao") || lower.contains("dial ") || lower.contains("call karo")) {
            val cleaned = text.replace(Regex("(?i)\\b(call|karo|phone|lagao|dial|to|ko)\\b"), "").trim()
            return ParsedCommand.Call(cleaned)
        }

        // 14. SMS composer
        if (lower.startsWith("sms ") || lower.startsWith("message ") || lower.contains("sms bhejo") || lower.contains("message bhejo")) {
            val cleaned = text.replace(Regex("(?i)\\b(sms|message|bhejo|send|to|ko)\\b"), "").trim()
            val number = Regex("""\+?\d{6,15}""").find(cleaned)?.value.orEmpty()
            val msg = if (number.isNotEmpty()) cleaned.replace(number, "").trim() else cleaned
            return ParsedCommand.Sms(number, msg)
        }

        // 15. YouTube search / play
        if (lower.contains("youtube") && (lower.contains("play") || lower.contains("search") || lower.contains("chalao") || lower.contains("pe "))) {
            val q = text.replace(Regex("(?i)\\b(youtube|on|pe|par|play|search|chalao|karo|lagao|song|video)\\b"), "").trim()
            if (q.isNotEmpty()) return ParsedCommand.SearchYouTube(q)
            return ParsedCommand.OpenApp("YouTube")
        }

        // 16. Maps navigation
        if (lower.startsWith("navigate ") || lower.contains("rasta batao") || (lower.contains("maps") && lower.contains("search"))) {
            val dest = text.replace(Regex("(?i)\\b(navigate|to|maps|pe|par|rasta|batao|search|directions|for)\\b"), "").trim()
            if (dest.isNotEmpty()) return ParsedCommand.Navigate(dest)
            return ParsedCommand.OpenApp("Maps")
        }

        // 17. Web search
        if (lower.startsWith("search ") || lower.startsWith("google ") || lower.contains("search karo") || lower.contains("google pe")) {
            val q = text.replace(Regex("(?i)\\b(google|search|karo|pe|par|on|for)\\b"), "").trim()
            if (q.isNotEmpty()) return ParsedCommand.SearchWeb(q)
        }

        // 18. Open App ("YouTube kholo", "open WhatsApp", "camera open karo")
        if (lower.contains("open") || lower.contains("kholo") || lower.contains("chalao") || lower.contains("launch") || lower.contains("खोलो")) {
            val app = text.replace(Regex("(?i)\\b(open|kholo|chalao|launch|karo|app|please|zara|खोलो)\\b"), "").trim()
            if (app.isNotEmpty()) return ParsedCommand.OpenApp(app)
        }

        // 19. Direct well-known app name spoken alone ("youtube", "whatsapp", "camera", "calculator")
        val quickApps = listOf("youtube", "whatsapp", "instagram", "chrome", "camera", "calculator", "maps", "spotify", "gmail", "settings", "photos", "gallery", "telegram", "play store", "clock")
        if (quickApps.any { lower == it || lower == "$it app" }) {
            return ParsedCommand.OpenApp(text)
        }

        return ParsedCommand.Unknown(text)
    }

    private fun extractTime(lower: String): Pair<Int, Int>? {
        val colonMatch = Regex("""(\d{1,2}):(\d{2})\s*(am|pm)?""").find(lower)
        if (colonMatch != null) {
            var h = colonMatch.groupValues[1].toIntOrNull() ?: return null
            val m = colonMatch.groupValues[2].toIntOrNull() ?: 0
            val ampm = colonMatch.groupValues[3]
            if (ampm == "pm" && h < 12) h += 12
            if (ampm == "am" && h == 12) h = 0
            if (ampm.isEmpty() && (lower.contains("shaam") || lower.contains("raat")) && h in 1..11) h += 12
            return h.coerceIn(0, 23) to m.coerceIn(0, 59)
        }
        val simpleMatch = Regex("""(\d{1,2})\s*(am|pm|baje)?""").find(lower)
        if (simpleMatch != null) {
            var h = simpleMatch.groupValues[1].toIntOrNull() ?: return null
            val tag = simpleMatch.groupValues[2]
            if (tag == "pm" && h < 12) h += 12
            if (tag == "am" && h == 12) h = 0
            if (tag != "am" && (lower.contains("shaam") || lower.contains("raat") || lower.contains("evening") || lower.contains("night")) && h in 1..11) {
                h += 12
            }
            if (h in 0..23) return h to 0
        }
        return null
    }

    private fun extractDurationSeconds(lower: String): Int? {
        var total = 0
        Regex("""(\d+)\s*(hour|hr|hrs|ghanta|ghante)""").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0) * 3600
        }
        Regex("""(\d+)\s*(minute|min|mins|minit|मिनट)""").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0) * 60
        }
        Regex("""(\d+)\s*(second|sec|secs|सेकंड)""").find(lower)?.let {
            total += (it.groupValues[1].toIntOrNull() ?: 0)
        }
        if (total > 0) return total
        val bare = Regex("""(\d+)""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
        return bare?.let { it * 60 }
    }
}
