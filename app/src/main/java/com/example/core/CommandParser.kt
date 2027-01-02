package com.example.core

import com.example.data.local.ParserEngine
import java.util.Locale

sealed interface ParsedCommand {
    data class Blocked(val reason: String) : ParsedCommand
    data class Torch(val on: Boolean) : ParsedCommand
    data class OpenSettings(val target: String) : ParsedCommand
    data object BatteryStatus : ParsedCommand
    data object RamStatus : ParsedCommand
    data object StorageStatus : ParsedCommand
    data object DeviceInfo : ParsedCommand
    data class RecentDownloads(val query: String = "") : ParsedCommand
    data object TimeAndDate : ParsedCommand
    data class RingerMode(val mode: String) : ParsedCommand
    data class Volume(val direction: String) : ParsedCommand
    data class Brightness(val direction: String) : ParsedCommand
    data class MediaControl(val action: String) : ParsedCommand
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
    data class WhatsAppMessage(val recipient: String, val message: String) : ParsedCommand
    data class SearchYouTube(val query: String) : ParsedCommand
    data class SearchWeb(val query: String) : ParsedCommand
    data class Navigate(val destination: String) : ParsedCommand
    data class OpenApp(val appName: String) : ParsedCommand
    data class ClickScreen(val target: String) : ParsedCommand
    data class TypeOnScreen(val text: String, val submit: Boolean = false) : ParsedCommand
    data class ScrollScreen(val direction: String) : ParsedCommand
    data object ReadScreen : ParsedCommand
    data object ScanPhoneMap : ParsedCommand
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
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedCommand.Unknown(trimmed)
        val text = normalizeHinglish(trimmed)
        val lower = text.lowercase(Locale.ROOT)

        // 1. Banking & Payment Safety Guard ALWAYS runs first when enabled
        if (bankingGuardEnabled &&
            (PrivacyRedactor.isRiskyBankingCommand(trimmed) || PrivacyRedactor.isRiskyBankingCommand(text))
        ) {
            return ParsedCommand.Blocked(
                "Blocked: banking, UPI payments, OTP, and PIN actions are disabled for your safety."
            )
        }

        // 1b. Detect complaints, negations, or meta-questions about unwanted actions
        //     (e.g. "google kyun open ho raha hai", "google mat khol", "still yaar google khul raha").
        val isComplaintOrNegation = isComplaintOrNegationPhrase(lower)
        val isGeneralAiQuestion = isGeneralQuestionOrAdvice(lower)

        // 2. Help / What can you do (only for explicit assistant-help queries, NOT "mujhe essay mein madad chahiye")
        if (lower == "help" || lower.contains("kya kar sakte") || lower.contains("kya kar sakta") ||
            lower == "commands" || lower == "madad" || lower == "kaise use karein" ||
            lower == "how to use macdive" || lower == "macdive help"
        ) {
            return ParsedCommand.Help(
                "Try: \"YouTube khol de\", \"skip ad\", \"like maar\", \"thoda neeche\", \"isme likh biryani\", \"screen pe kya hai\", \"wapis ja\", ya \"phone assistant kholo\"."
            )
        }

        // 2a. Hand off to phone's built-in AI Assistant ONLY on explicit open commands
        //     (never on casual chat mentioning "gemini" API keys, models, or "ask ai").
        if (!isComplaintOrNegation &&
            (lower.contains("open phone ai") || lower.contains("phone assistant kholo") ||
                lower.contains("open system assistant") || lower.contains("google assistant kholo") ||
                lower.contains("open google assistant") || lower == "phone ai" || lower == "system assistant")
        ) {
            return ParsedCommand.OpenSystemAssistant
        }

        // 2b. Live Cursor Demo / Test
        if (lower.contains("cursor test") || lower.contains("pointer dikhao") || lower.contains("test cursor") ||
            lower.contains("cursor dikhao") || lower.contains("cursor check")
        ) {
            return ParsedCommand.CursorDemo
        }

        if (lower.contains("scan phone") || lower.contains("phone scan") || lower.contains("map my phone") ||
            lower.contains("phone map") || lower.contains("apps scan") || lower.contains("app scan") ||
            lower.contains("phone yaad") || lower.contains("scan apps")
        ) {
            return ParsedCommand.ScanPhoneMap
        }

        // 2c. Screen reading ("screen pe kya hai", "read screen", "buttons batao", "yaha kya dikh raha")
        if (lower.contains("screen pe kya") || lower.contains("screen par kya") || lower.contains("screen mein kya") ||
            lower.contains("what is on screen") || lower.contains("what's on screen") ||
            lower.contains("read screen") || lower.contains("screen padho") || lower.contains("screen read") ||
            lower.contains("buttons batao") || lower.contains("kya dikh raha") || lower.contains("yahan kya hai")
        ) {
            return ParsedCommand.ReadScreen
        }

        // 2d. Common quick button taps in everyday Hinglish (YouTube / Reels / WhatsApp / Dialogs)
        quickButtonCommand(lower)?.let { return ParsedCommand.ClickScreen(it) }

        // 2e. Scroll & Swipe ("thoda neeche", "aur neeche", "neeche kar", "upar kar", "next reel", "swipe left")
        when {
            lower.contains("next reel") || lower.contains("next video") || lower.contains("agla video") ||
                lower.contains("agla reel") || lower.contains("next short") || lower.contains("agla short") ||
                lower.contains("aage video") || lower.contains("dusra video") || lower.contains("doosra video") ->
                return ParsedCommand.ScrollScreen("NEXT_REEL")
            lower.contains("previous reel") || lower.contains("previous video") || lower.contains("pichla video") ||
                lower.contains("pichla reel") || lower.contains("pichla short") || lower.contains("peeche video") ->
                return ParsedCommand.ScrollScreen("PREV_REEL")
            lower.contains("scroll down") || lower.contains("neeche scroll") || lower.contains("neeche jao") ||
                lower.contains("thoda neeche") || lower.contains("aur neeche") || lower.contains("neeche kar") ||
                lower.contains("neeche dekho") || lower.contains("neeche khisko") || lower.contains("scroll karo") ||
                lower == "neeche" || lower == "down" || lower.contains("नीचे") ->
                return ParsedCommand.ScrollScreen("DOWN")
            lower.contains("scroll up") || lower.contains("upar scroll") || lower.contains("upar jao") ||
                lower.contains("thoda upar") || lower.contains("aur upar") || lower.contains("upar kar") ||
                lower.contains("upar dekho") || lower.contains("top pe ja") || lower == "upar" ||
                lower == "up" || lower.contains("ऊपर") ->
                return ParsedCommand.ScrollScreen("UP")
            lower.contains("swipe left") || lower.contains("left swipe") || lower.contains("baaye swipe") ||
                lower.contains("left kar") || lower.contains("aage swipe") ->
                return ParsedCommand.ScrollScreen("LEFT")
            lower.contains("swipe right") || lower.contains("right swipe") || lower.contains("daaye swipe") ||
                lower.contains("right kar") ->
                return ParsedCommand.ScrollScreen("RIGHT")
        }

        // 2f. Type / Write on active screen text field ("type hello", "isme likh biryani", "search mein dal ...")
        val typeStartRegex = Regex(
            "(?i)^(?:type|likho|likh\\s+de|likh\\s+do|likh|write|enter|isme\\s+likho?|yahan\\s+likho?|search\\s+(?:mein|me|box\\s+mein|box\\s+me)\\s+(?:dal|daal|daalo|likho?|type)|daal\\s+de|daal\\s+do)\\s+(.+)$"
        )
        typeStartRegex.find(text)?.let { match ->
            val payload = match.groupValues[1].trim()
            val submit = lower.endsWith(" and search") || lower.endsWith(" and send") ||
                lower.endsWith(" aur bhejo") || lower.endsWith(" aur search") ||
                lower.contains("search mein") || lower.contains("search me")
            val cleaned = payload.replace(Regex("(?i)\\s+(and search|and send|aur bhejo|aur search|search karo)$"), "").trim()
            if (cleaned.isNotEmpty()) return ParsedCommand.TypeOnScreen(cleaned, submit)
        }
        val likhPhraseRegex = Regex("(?i)\\b(?:mein|me)\\s+(?:likho|likh\\s+de|likh\\s+do|likh)(?!a|i|e)\\b")
        if (!isGeneralAiQuestion && likhPhraseRegex.containsMatchIn(lower)) {
            val after = text.replace(Regex("(?i).*?(?:likho|likh\\s+de|likh\\s+do|likh)\\s+"), "").trim()
            if (after.isNotEmpty() && !after.equals(text, ignoreCase = true) && !after.lowercase(Locale.ROOT).startsWith("kya")) {
                return ParsedCommand.TypeOnScreen(after, submit = true)
            }
        }

        // 2f-2. Explicit YouTube / Maps / Web Search BEFORE broad ClickScreen/OpenApp so
        // "YouTube pe songs search kar", "biryani search karo", "virat kohli dhundho" always work!
        val isButtonClickPhrase = lower.contains("search button") || lower.contains("search icon") ||
            lower.contains("search box") || lower.contains("search bar") ||
            lower == "click search" || lower == "tap search" || lower.contains("search dabao") ||
            lower.contains("search daba") || lower == "search click" || lower == "search tap"
        if (!isButtonClickPhrase && !isComplaintOrNegation && !isGeneralAiQuestion) {
            parseSearchOrPlayCommand(text, lower)?.let { return it }
        }

        // 2g. Tap / Click any visible button or text ("click Subscribe", "tap Search", "Like daba de", "pehla wala click karo")
        val clickStartRegex = Regex("(?i)^(?:click|tap|press|touch|select|hit|daba|dabao)\\s+(?:on\\s+|pe\\s+|par\\s+)?(?:the\\s+)?(.+?)(?:\\s+(?:button|wala|ko|kar|karo|de|do))?$")
        clickStartRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotEmpty()) return ParsedCommand.ClickScreen(normalizeOrdinal(target))
        }
        val hasWordMaar = Regex("""(?i)\b(maar|maaro)\b""").containsMatchIn(lower)
        if (!isGeneralAiQuestion && (
            lower.contains("pe click") || lower.contains("par click") || lower.contains("pe tap") ||
            lower.contains("par tap") || lower.contains("pe touch") || lower.contains("par touch") ||
            lower.contains("dabao") || lower.contains("daba do") || lower.contains("daba de") ||
            lower.contains("click kar") || lower.contains("click karo") || lower.contains("tap kar") ||
            lower.contains("tap karo") || hasWordMaar || lower.contains("दबाओ") || lower.contains("क्लिक")
            )
        ) {
            val target = text.replace(
                Regex("(?i)\\b(pe|par|click|tap|karo|kar|dabao|daba|do|de|button|ko|press|touch|maar|maaro|wala|दबाओ|क्लिक)\\b"),
                ""
            ).trim()
            if (target.isNotEmpty()) return ParsedCommand.ClickScreen(normalizeOrdinal(target))
        }

        // 3. Floating Voice Orb / Live Cursor Mode
        if (!isGeneralAiQuestion &&
            (lower.contains("cursor") || lower.contains("orb") || lower.contains("floating button") || lower.contains("bubble"))
        ) {
            val turnOff = lower.contains("off") || lower.contains("band") || lower.contains("hide") || lower.contains("stop")
            return ParsedCommand.ToggleOrb(!turnOff)
        }

        // 4. Flashlight / Torch (only for explicit torch/flashlight control, NOT "sunlight ke fayde" or "flash sale")
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            (lower.contains("torch") || lower.contains("flashlight") || lower.contains("flash light") ||
                lower.contains("batti") || lower.contains("टॉर्च") ||
                (lower.contains("light") && (lower.contains("on") || lower.contains("off") || lower.contains("jalo") || lower.contains("jalao") || lower.contains("band"))))
        ) {
            val turnOff = lower.contains("off") || lower.contains("band") || lower.contains("bund") || lower.contains("बंद") || lower.contains("disable")
            return ParsedCommand.Torch(!turnOff)
        }

        // 5. Battery status (only when actually asking current charge level, NOT "battery life kaise badhaun")
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            (lower.contains("battery") || lower.contains("बैटरी") || lower == "charge" || lower.contains("charging"))
        ) {
            return ParsedCommand.BatteryStatus
        }

        // 5b. RAM / Memory status (live device RAM — distinct from "RAM kya hoti hai?")
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            Regex("""(?i)\b(ram|रैम)\b""").containsMatchIn(lower) &&
            Regex("""(?i)\b(kitni|kitna|free|available|khali|bachi|bacha|used|total|status|check|how\s+much|mere\s+phone|phone\s+mein|device|mera\s+phone|mein|me|show|bata|batao)\b""").containsMatchIn(lower)
        ) {
            return ParsedCommand.RamStatus
        }

        // 5c. Storage status (live internal storage — distinct from "storage kya hota hai?")
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            (Regex("""(?i)\b(storage|space|स्टोरेज)\b""").containsMatchIn(lower) || lower.contains("disk space") || lower.contains("internal memory")) &&
            Regex("""(?i)\b(kitni|kitna|free|available|khali|bachi|bacha|used|total|full|status|check|how\s+much|left|remaining|mere\s+phone|phone\s+mein|device|mein|me|show|bata|batao)\b""").containsMatchIn(lower)
        ) {
            return ParsedCommand.StorageStatus
        }

        // 5d. Device specs / info
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            Regex("""(?i)\b(phone\s+specs?|device\s+info|phone\s+info|android\s+version|model\s+name|phone\s+details|kaunsa\s+phone)\b""").containsMatchIn(lower)
        ) {
            return ParsedCommand.DeviceInfo
        }

        // 5e. Recent downloads / safe file lookup via Android Downloads / SAF
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            (Regex("""(?i)\b(download|downloads|downloaded|file|files|pdf|document|डाउनलोड|फाइल)\b""").containsMatchIn(lower) &&
                Regex("""(?i)\b(dikha|dikhao|show|open|khol|kholo|find|search|dhund|dhundho|recent|kal|last|latest|woh|wo|meri|mere|my)\b""").containsMatchIn(lower)) &&
            !lower.contains("model") && !lower.contains("gguf") && !lower.contains("youtube")
        ) {
            val cleanedQuery = text.replace(
                Regex("""(?i)\b(kal|jo|file|files|download|downloaded|downloads|ki|thi|tha|the|woh|wo|dikha|dikhao|show|open|khol|kholo|please|bhai|yaar|mujhe|meri|mere|recent|latest|last|karo|kar|do|de)\b"""),
                " "
            ).replace(Regex("""\s+"""), " ").trim()
            return ParsedCommand.RecentDownloads(cleanedQuery)
        }

        // 6. Date / Time (only when actually asking current time/date, NOT "time management" or "screen time kam kaise karein")
        if (!isGeneralAiQuestion && !isComplaintOrNegation &&
            (lower.contains("time") || lower.contains("samay") || lower.contains("date") || lower.contains("tarikh") || lower.contains("aaj ka din") || lower.contains("समय"))
        ) {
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

        // 10b. Media playback controls (Spotify / YouTube Music / system media session)
        when {
            lower.contains("next song") || lower.contains("next track") || lower.contains("agla gaana") ||
                lower.contains("next gaana") || lower.contains("agla gana") || lower.contains("skip song") ->
                return ParsedCommand.MediaControl("NEXT")
            lower.contains("previous song") || lower.contains("prev song") || lower.contains("pichla gaana") ||
                lower.contains("pichla gana") || lower.contains("previous track") ->
                return ParsedCommand.MediaControl("PREVIOUS")
            lower.contains("pause music") || lower.contains("pause song") || lower.contains("gaana roko") ||
                lower.contains("gana roko") || lower.contains("music roko") || lower.contains("music band") ||
                lower.contains("stop music") || lower.contains("stop song") || lower.contains("gaana band") ->
                return ParsedCommand.MediaControl("PAUSE")
            lower.contains("resume music") || lower.contains("resume song") || lower.contains("play pause") ||
                lower.contains("play/pause") || lower.contains("gaana chalu") ->
                return ParsedCommand.MediaControl("PLAY_PAUSE")
        }

        // 10c. Screen brightness control
        if (lower.contains("brightness") || lower.contains("roshni") || lower.contains("chamak")) {
            val pct = Regex("""(\d{1,3})\s*%?""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
            return when {
                pct != null -> ParsedCommand.Brightness(pct.coerceIn(5, 100).toString())
                lower.contains("full") || lower.contains("max") || lower.contains("zyada") -> ParsedCommand.Brightness("MAX")
                lower.contains("low") || lower.contains("min") -> ParsedCommand.Brightness("LOW")
                lower.contains("down") || lower.contains("kam") || lower.contains("ghatao") -> ParsedCommand.Brightness("DOWN")
                lower.contains("up") || lower.contains("badhao") || lower.contains("zyada") || lower.contains("tez") -> ParsedCommand.Brightness("UP")
                else -> ParsedCommand.OpenSettings("DISPLAY")
            }
        }

        // 11. Accessibility global actions
        when {
            lower.contains("screenshot") || lower.contains("screen shot") || lower.contains("स्क्रीनशॉट") ->
                return ParsedCommand.AccessibilityGlobal("SCREENSHOT")
            lower.contains("go home") || lower == "home" || lower.contains("home screen") ||
                lower.contains("home pe ja") || lower.contains("bahar nikal") || lower.contains("sab band") ->
                return ParsedCommand.AccessibilityGlobal("HOME")
            lower.contains("go back") || lower == "back" || lower.contains("peeche jao") ||
                lower.contains("peeche aa") || lower.contains("wapis ja") || lower.contains("wapis aa") ||
                lower.contains("bahar aa") || lower.contains("back kar") || lower.contains("back karo") ->
                return ParsedCommand.AccessibilityGlobal("BACK")
            lower.contains("recent") || lower.contains("pichla app") || lower.contains("background app") ->
                return ParsedCommand.AccessibilityGlobal("RECENTS")
            lower.contains("notification") && (lower.contains("open") || lower.contains("show") || lower.contains("kholo") || lower.contains("khol")) ->
                return ParsedCommand.AccessibilityGlobal("NOTIFICATIONS")
            lower.contains("quick setting") || lower.contains("upar se kheecho") ->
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
        if (lower.startsWith("call ") || lower.contains("phone lagao") || lower.contains("dial ") || lower.contains("call karo") || lower.contains("call kar")) {
            val cleaned = text.replace(Regex("(?i)\\b(call|karo|kar|phone|lagao|dial|to|ko)\\b"), "").trim()
            return ParsedCommand.Call(cleaned)
        }

        // 14. SMS composer
        if (lower.startsWith("sms ") || lower.startsWith("message ") || lower.contains("sms bhejo") || lower.contains("message bhejo")) {
            val cleaned = text.replace(Regex("(?i)\\b(sms|message|bhejo|send|to|ko)\\b"), "").trim()
            val number = Regex("""\+?\d{6,15}""").find(cleaned)?.value.orEmpty()
            val msg = if (number.isNotEmpty()) cleaned.replace(number, "").trim() else cleaned
            if (lower.contains("whatsapp")) return ParsedCommand.WhatsAppMessage(number, msg.replace(Regex("(?i)whatsapp|pe|par"), "").trim())
            return ParsedCommand.Sms(number, msg)
        }

        // 14b. WhatsApp quick message composer ("whatsapp pe hi bhejo", "whatsapp message 9876543210 hello")
        if (lower.contains("whatsapp") && (lower.contains("message") || lower.contains("msg") || lower.contains("bhejo") || lower.contains("send"))) {
            val cleaned = text.replace(Regex("(?i)\\b(whatsapp|message|msg|bhejo|send|pe|par|ko|on|mein|me|karo|kar|de|do)\\b"), " ").replace(Regex("""\s+"""), " ").trim()
            val number = Regex("""\+?\d{10,15}""").find(cleaned)?.value.orEmpty()
            val msg = if (number.isNotEmpty()) cleaned.replace(number, "").trim() else cleaned
            return ParsedCommand.WhatsAppMessage(number, msg)
        }

        // 18. Open App ("YouTube khol", "YouTube khol de", "युटुब ओपन कर", "WhatsApp chalu karo", "open camera")
        val openIntentRegex = Regex("""(?i)\b(open|kholo|khol|chalao|chalu|launch|start)\b""")
        if (!isComplaintOrNegation && !isGeneralAiQuestion &&
            (openIntentRegex.containsMatchIn(lower) || lower.contains("pe ja") || lower.contains("par ja"))
        ) {
            val cleanedApp = text.replace(
                Regex("(?i)\\b(open|kholo|khol|chalao|chalu|launch|start|karo|kar|de|do|pe|par|ja|jao|app|please|zara|bhai|yaar|mujhe|mera|meri)\\b"),
                ""
            ).replace(Regex("""\s+"""), " ").trim().trim('.', '!', '?', ',', '।', ';', ':').trim()
            val words = cleanedApp.split(" ").filter { it.isNotBlank() }
            val looksLikeSentence = cleanedApp.lowercase(Locale.ROOT).let { c ->
                c.contains("mein ") || c.contains("me ") || c.contains("karke") ||
                    c.contains("model") || c.contains("upload") || c.contains("download") ||
                    c.contains("unlimited") || c.contains("मॉडल") || c.contains("अपलोड") ||
                    c.contains("अनलिमिटेड") || c.contains("करके") || c.contains("samajh") ||
                    c.contains("dobara") || c.contains("search") || c.contains("api") ||
                    c.contains("key") || c.contains("error") || c.contains("bug") ||
                    c.contains("and all") || c.contains("sab") || c.contains("kuch") ||
                    c.contains("karne") || c.contains("karen") || c.contains("lagta") ||
                    c.contains("ho raha") || c.contains("ho rha") || c.contains("kaise") ||
                    c.contains("kya") || c.contains("simple") || c.contains("matlab")
            }
            if (words.size in 1..3 && !looksLikeSentence) {
                return ParsedCommand.OpenApp(resolveAppAlias(cleanedApp))
            }
        }

        // 19. Direct well-known app name spoken alone ("youtube", "whatsapp", "insta", "camera").
        //     NOTE: Ambiguous/high-echo single words like "google" and "phone" are intentionally
        //     excluded here so ambient speech or TTS echo never pops Google by itself.
        if (!isComplaintOrNegation) {
            val quickApps = mapOf(
                "youtube studio" to "YouTube Studio", "yt studio" to "YouTube Studio",
                "youtube music" to "YouTube Music", "yt music" to "YouTube Music",
                "youtube" to "YouTube", "yt" to "YouTube",
                "whatsapp" to "WhatsApp", "wp" to "WhatsApp",
                "instagram" to "Instagram", "insta" to "Instagram",
                "facebook" to "Facebook", "fb" to "Facebook",
                "chrome" to "Chrome",
                "camera" to "Camera", "cam" to "Camera",
                "calculator" to "Calculator", "calc" to "Calculator",
                "maps" to "Maps",
                "spotify" to "Spotify",
                "gmail" to "Gmail",
                "settings" to "Settings",
                "photos" to "Photos",
                "gallery" to "Gallery",
                "telegram" to "Telegram",
                "play store" to "Play Store",
                "capcut" to "CapCut",
                "bgmi" to "BGMI",
                "pubg" to "PUBG",
                "free fire" to "Free Fire",
                "vn" to "VN",
                "kinemaster" to "KineMaster",
                "snapseed" to "Snapseed",
                "picsart" to "PicsArt",
                "meesho" to "Meesho",
                "flipkart" to "Flipkart",
                "amazon" to "Amazon",
                "clock" to "Clock",
            )
            quickApps[lower]?.let { return ParsedCommand.OpenApp(it) }
            quickApps[lower.removeSuffix(" app").trim()]?.let { return ParsedCommand.OpenApp(it) }
        }

        return ParsedCommand.Unknown(trimmed)
    }

    /**
     * Returns true when the user is negating an action, complaining about unwanted app launches,
     * or asking a meta-question about why something is happening (e.g. "Google mat khol",
     * "Still yaar google and all open karen lagta hai khud hi", "bar bar google khul raha hai").
     */
    fun isComplaintOrNegationPhrase(rawOrLower: String): Boolean {
        val l = rawOrLower.lowercase(Locale.ROOT)
        return Regex(
            """(?i)\b(mat|nahi|nhi|naa|dont|don't|never|kyun|kyu|why|khud|apne\s+aap|baar\s*baar|bar\s*bar|again\s+and\s+again|ho\s+raha|ho\s+rha|kar\s+raha|kar\s+rha|khul\s+raha|khul\s+rha|open\s+kar\s+raha|open\s+karen\s+lagta|karne\s+lagta|lagta\s+hai|problem|issue|galat|galti|bug|glitch|still|keeps\s+opening|keep\s+opening|stop\s+opening)\b"""
        ).containsMatchIn(l)
    }

    fun isLikelyNoise(raw: String): Boolean {
        val cleaned = raw.trim()
        if (cleaned.length < 2) return true
        val lettersOrDigits = cleaned.count { it.isLetterOrDigit() || it in '\u0900'..'\u097F' }
        return lettersOrDigits < 2
    }

    /**
     * Detects open-ended knowledge, advice, or how-to questions (e.g. "time management kaise karun",
     * "battery life kaise badhaun", "sunlight ke fayde", "RAM kya hoti hai?", "iska matlab simple language mein samjha")
     * so simple keyword rules don't hijack them away from the AI brain!
     */
    fun isGeneralQuestionOrAdvice(rawOrLower: String): Boolean {
        val l = rawOrLower.lowercase(Locale.ROOT)
        // Explicit live-status questions stay instant/local
        if (Regex("""(?i)\b(time\s+kya|kya\s+time|kitna\s+baja|kitne\s+baje|what\s+time|current\s+time|aaj\s+ki\s+date|what\s+date|battery\s+kitni|kitni\s+battery|battery\s+percent|battery\s+level|kitni\s+ram|ram\s+kitni|kitni\s+storage|storage\s+kitni|storage\s+bachi|kitna\s+space|space\s+bacha|how\s+much\s+(?:ram|storage|space|battery))\b""").containsMatchIn(l)) {
            return false
        }
        return Regex(
            """(?i)\b(kaise|how\s+to|how\s+do|how\s+does|how\s+is|what\s+is|what\s+are|who\s+is|who\s+was|why\s+is|why\s+do|when\s+did|where\s+is|fayde|benefits|nuksaan|tips|badhaun|badhaye|kam\s+kare|management|difference|meaning|matlab|explain|samjhao|samjha|simple\s+language|aasaan\s+bhasha|essay|story|poem|shayari|caption|email|code|program|recipe|plan|advice|suggest|best\s+way|kya\s+hota|kya\s+hoti|kya\s+hote|kya\s+hai|translate|anuvad|definition|paribhasha|iska\s+matlab|history\s+of|science\s+behind)\b"""
        ).containsMatchIn(l)
    }

    private fun parseSearchOrPlayCommand(text: String, lower: String): ParsedCommand? {
        val hasYouTube = lower.contains("youtube") || lower.contains(" yt ") || lower.startsWith("yt ") || lower.endsWith(" yt")
        val hasMaps = lower.contains("maps") || lower.contains("rasta") || lower.contains("directions") || lower.contains("navigate")
        // Strict web search verbs only — NEVER treat bare word "google" or "find" as a browser search command!
        val hasExplicitSearchVerb = Regex("""(?i)\b(search|dhundho|dhundo|dhoondo|khojo|google\s+karo|google\s+kar)\b""").containsMatchIn(lower) ||
            Regex("""(?i)\b(google|chrome|browser)\s+(pe|par|per|mein|me|on)\b.*\b(search|dhund|khoj|dekho)\b""").containsMatchIn(lower) ||
            Regex("""(?i)\bsearch\b.*\b(on|pe|par|in)\s+(google|chrome|web|browser)\b""").containsMatchIn(lower)
        // Strict play verbs — avoid bare "laga" which matches casual Hinglish like "time laga" or "open karne lagta hai"!
        val hasPlayVerb = Regex("""(?i)\b(play|bajao|baja|sunao)\b""").containsMatchIn(lower) ||
            Regex("""(?i)\b(song|gaana|gana|gaane|music|video)\s+lagao\b""").containsMatchIn(lower)
        val hasMusicOrVideoHint = Regex("""(?i)\b(song|songs|gaana|gana|gaane|music|video|videos|reel|reels|trailer|news|movie)\b""").containsMatchIn(lower)

        val fillerWords = Regex(
            """(?i)\b(youtube|yt|google|chrome|browser|maps|map|app|on|in|for|pe|par|per|mein|me|mai|ko|ke|ki|ka|se|search|find|lookup|look|up|dhundho|dhundo|dhundh|dhund|dhoondo|dhoond|khojo|khoj|pata|lagao|laga|play|bajao|baja|sunao|chalao|chala|dikhao|dikha|batao|bata|karo|kar|karna|kardo|karde|de|do|please|zara|bhai|yaar|mujhe|ek|open|kholo|khol|rasta|directions|navigate|to|toh|thoda|wala)\b"""
        )

        // A) Maps / Navigation search
        if (hasMaps && (hasExplicitSearchVerb || lower.startsWith("navigate") || lower.contains("rasta") || lower.contains("directions") || lower.contains("pe ") || lower.contains("par ") || lower.contains("to "))) {
            val dest = text.replace(fillerWords, " ").replace(Regex("""\s+"""), " ").trim()
            if (dest.isNotEmpty()) return ParsedCommand.Navigate(dest)
            return ParsedCommand.OpenApp("Maps")
        }

        // B) YouTube search / play
        if (hasYouTube && (hasExplicitSearchVerb || hasPlayVerb || hasMusicOrVideoHint ||
                lower.contains("chalao") || lower.contains("chala") || lower.contains("dikhao") ||
                lower.contains("pe ") || lower.contains("par ") || lower.contains("per ") ||
                lower.contains("mein ") || lower.contains("me "))
        ) {
            val ytStrip = Regex(
                """(?i)\b(youtube|yt|on|in|for|pe|par|per|mein|me|mai|search|find|dhundho|dhundo|dhundh|dhund|dhoondo|dhoond|khojo|khoj|play|bajao|baja|sunao|chalao|chala|lagao|laga|dikhao|dikha|karo|kar|karna|kardo|karde|kholo|khol|open|karke|de|do|please|zara|bhai|yaar|mujhe)\b"""
            )
            val q = text.replace(ytStrip, " ").replace(Regex("""\s+"""), " ").trim()
            if (q.isNotEmpty()) return ParsedCommand.SearchYouTube(q)
            return ParsedCommand.OpenApp("YouTube")
        }

        // C) Direct play/song/video request without explicitly saying "YouTube"
        if (hasPlayVerb || (hasMusicOrVideoHint && (lower.contains("dikhao") || lower.contains("chalao") || lower.contains("sunao") || hasExplicitSearchVerb))) {
            val q = text.replace(
                Regex("""(?i)\b(play|bajao|baja|sunao|chalao|chala|lagao|laga|dikhao|dikha|search|find|dhundho|dhundo|khojo|karo|kar|kardo|karde|de|do|please|zara|bhai|yaar|mujhe|ek|ko|pe|par|mein|me)\b"""),
                " "
            ).replace(Regex("""\s+"""), " ").trim()
            if (q.isNotEmpty() && !lower.contains("video call")) {
                return ParsedCommand.SearchYouTube(q)
            }
        }

        // D) Explicit Web / Google search ONLY when the user explicitly asks to search
        //    (e.g., "google pe biryani search karo", "search weather on google", "virat kohli dhundho").
        //    General questions like "aaj ka mausam batao" or "what is python" stay inside MACdive
        //    so the active AI model (Gemini/ChatGPT/etc.) answers directly instead of opening Google!
        if (hasExplicitSearchVerb && !lower.contains("button")) {
            val q = text.replace(fillerWords, " ").replace(Regex("""\s+"""), " ").trim()
            if (q.isNotEmpty()) return ParsedCommand.SearchWeb(q)
        }

        return null
    }

    internal fun normalizeHinglish(raw: String): String {
        var s = raw.trim()
        // Devanagari -> Hinglish action & app keywords (preserves actual query nouns untouched!)
        val devanagariMap = listOf(
            "यूट्यूब" to "youtube", "युट्यूब" to "youtube", "यूटुब" to "youtube", "युटुब" to "youtube", "यु ट्यूब" to "youtube",
            "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "व्हाट्सअप" to "whatsapp", "वाट्सएप" to "whatsapp", "वाट्सऐप" to "whatsapp",
            "इंस्टाग्राम" to "instagram", "इंस्टा ग्राम" to "instagram", "इंस्टा" to "instagram",
            "फेसबुक" to "facebook", "टेलीग्राम" to "telegram", "स्पॉटिफाई" to "spotify",
            "कैपकट" to "capcut", "कैप कट" to "capcut", "कपकट" to "capcut",
            "बीजीएमआई" to "bgmi", "बीजीएमई" to "bgmi", "पबजी" to "pubg", "फ्री फायर" to "free fire",
            "स्नैपसीड" to "snapseed", "काइनमास्टर" to "kinemaster", "पिक्सआर्ट" to "picsart",
            "मीशो" to "meesho", "फ्लिपकार्ट" to "flipkart", "अमेज़न" to "amazon",
            "न्यू" to "new", "एडिट" to "edit", "क्रिएट" to "create", "प्रोजेक्ट" to "project",
            "गूगल" to "google", "क्रोम" to "chrome", "कैमरा" to "camera", "कैलकुलेटर" to "calculator",
            "सेटिंग्स" to "settings", "सेटिंग" to "settings", "गैलरी" to "gallery",
            "मैप्स" to "maps", "मैप" to "maps", "प्ले स्टोर" to "play store", "जीमेल" to "gmail",
            "ओपन" to "open", "खोलो" to "kholo", "खोल दो" to "khol do", "खोल दे" to "khol de", "खोल" to "khol",
            "चालू करो" to "chalu karo", "चालू कर" to "chalu kar", "चालू" to "chalu",
            "बंद करो" to "band karo", "बंद" to "band", "चलाओ" to "chalao", "चला" to "chala",
            "लगाओ" to "lagao", "लगा" to "laga", "दिखाओ" to "dikhao", "दिखा" to "dikha",
            "बताओ" to "batao", "बता" to "bata", "बजाओ" to "bajao", "बजा" to "baja",
            "सुनाओ" to "sunao", "गाना" to "gaana", "गाने" to "gaane", "सॉन्ग" to "song", "वीडियो" to "video",
            "नीचे स्क्रॉल" to "neeche scroll", "ऊपर स्क्रॉल" to "upar scroll",
            "स्क्रॉल" to "scroll", "स्वाइप" to "swipe", "सर्च" to "search", "खोजो" to "khojo", "खोज" to "khoj",
            "ढूंढो" to "dhundho", "ढूँढो" to "dhundho", "ढूंढ" to "dhundh", "ढूँढ" to "dhundh",
            "प्ले" to "play", "पता करो" to "pata karo", "पता लगाओ" to "pata lagao",
            "नीचे" to "neeche", "ऊपर" to "upar", "थोड़ा" to "thoda", "ज़रा" to "zara", "जरा" to "zara",
            "पीछे जाओ" to "peeche jao", "पीछे" to "peeche", "वापस जाओ" to "wapis ja", "वापस" to "wapis",
            "होम स्क्रीन" to "home screen", "होम" to "home", "बैक" to "back",
            "दबाओ" to "dabao", "क्लिक करो" to "click karo", "क्लिक" to "click", "टैप" to "tap", "बटन" to "button",
            "लिखो" to "likho", "टाइप करो" to "type", "टाइप" to "type", "लाइक" to "like",
            "सब्सक्राइब" to "subscribe", "स्किप" to "skip", "शेयर" to "share", "कमेंट" to "comment",
            "भेजो" to "send", "टॉर्च" to "torch", "बैटरी" to "battery", "समय" to "time", "टाइम" to "time",
            "अलार्म" to "alarm", "टाइमर" to "timer", "साइलेंट" to "silent", "वाइब्रेट" to "vibrate",
            "वॉल्यूम" to "volume", "म्यूट" to "mute", "स्क्रीनशॉट" to "screenshot", "स्क्रीन" to "screen",
            "आवाज़" to "awaaz", "आवाज" to "awaaz", "मैसेज" to "message", "फ़ोन" to "phone", "फोन" to "phone",
            "माइक" to "mic", "चुप" to "chup", "रुक जाओ" to "ruk jao", "रुक" to "ruk", "बस" to "bas",
            "अगला" to "next", "पिछला" to "previous", "रील" to "reel", "रास्ता" to "rasta",
            "करना" to "karna", "करो" to "karo", "कर" to "kar", "दो" to "do", "दे" to "de",
            "पर" to "par", "पे" to "pe", "में" to "mein", "को" to "ko", "भाई" to "bhai", "यार" to "yaar",
            "और" to "aur", "नमस्ते" to "namaste", "हैलो" to "hello", "हेलो" to "hello", "धन्यवाद" to "thank you", "शुक्रिया" to "shukriya",
            "स्टोरेज" to "storage", "रैम" to "ram", "कितनी" to "kitni", "कितना" to "kitna", "बची" to "bachi", "बचा" to "bacha",
            "डाउनलोड" to "download", "फाइल" to "file", "फाइलें" to "files", "मतलब" to "matlab", "समझाओ" to "samjhao", "समझा" to "samjha",
            "ब्राइटनेस" to "brightness", "कम" to "kam", "ज़्यादा" to "zyada", "ज्यादा" to "zyada", "बढ़ाओ" to "badhao",
        )
        // Use Unicode letter/mark/digit boundaries so short Devanagari tokens (कर, पर, दो, दे, कम)
        // NEVER corrupt longer words like दोस्त, परिवार, करियर, देखो, or डाउनलोड!
        for ((src, dst) in devanagariMap) {
            if (s.contains(src)) {
                val pattern = Regex("(?<![\\p{L}\\p{M}\\p{N}])${Regex.escape(src)}(?![\\p{L}\\p{M}\\p{N}])")
                s = pattern.replace(s, " $dst ")
            }
        }

        // Common speech-to-text phonetic fixes for Indian English / Hinglish
        val regexFixes = listOf(
            Regex("""(?i)\byou\s+tube\b""") to "youtube",
            Regex("""(?i)\b(what'?s\s*up|watt\s*sapp|whats\s+app|what\s+sap)\b""") to "whatsapp",
            Regex("""(?i)\binsta\s+gram\b""") to "instagram",
            Regex("""(?i)\bface\s+book\b""") to "facebook",
            Regex("""(?i)\btele\s+gram\b""") to "telegram",
            Regex("""(?i)\bspoti\s+fy\b""") to "spotify",
            Regex("""(?i)\b(kaipakat|kaip\s+kat|kap\s+kat|kapkat|cap\s+cut|kep\s+kat|kepkat|cat\s+cut)\b""") to "capcut",
            Regex("""(?i)\b(bijiema+i+e*|bijiemai|bijiyemai|b\s*g\s*m\s*i|bgm\s*i|beegmi|bji\s*mai)\b""") to "bgmi",
            Regex("""(?i)\b(pub\s+g|pabji|pub\s+ji)\b""") to "pubg",
            Regex("""(?i)\bfreefire\b""") to "free fire",
            Regex("""(?i)\b(kine\s+master|kainmaster)\b""") to "kinemaster",
            Regex("""(?i)\b(pix\s*art|pics\s+art)\b""") to "picsart",
            Regex("""(?i)\b(nyu|niyu|nu)\b""") to "new",
            Regex("""(?i)\b(gogle|gugle|goggle)\b""") to "google",
            Regex("""(?i)\b(scrol|skrol|skroll)\b""") to "scroll",
            Regex("""(?i)\b(sarch|sarsh|serch|sharch|surch)\b""") to "search",
            Regex("""(?i)\b(dhundo|dhoondho|dhoondo|dhoondh|dhund)\b""") to "dhundho",
            Regex("""(?i)\b(subskribe|subscrib|sub scribe)\b""") to "subscribe",
            Regex("""(?i)\b(komment|koment)\b""") to "comment",
            Regex("""(?i)\b(niche|neche|nichi)\b""") to "neeche",
            Regex("""(?i)\b(ooper|uper|uppar)\b""") to "upar",
            Regex("""(?i)\b(vapas|vapis|wapas|waapas)\b""") to "wapis",
            Regex("""(?i)\b(piche|peche|pichhe)\b""") to "peeche",
            Regex("""(?i)\b(skrin|scren)\b""") to "screen",
            Regex("""(?i)\b(karsor|curser|carsor)\b""") to "cursor",
            Regex("""(?i)\b(aawaz|awaz|avaaz)\b""") to "awaaz",
            Regex("""(?i)\b(kr|kro)\b""") to "karo",
            Regex("""(?i)\b(krdo|kardo)\b""") to "kar do",
            Regex("""(?i)\b(krde|karde)\b""") to "kar de",
            Regex("""(?i)\b(mick|maik)\b""") to "mic",
        )
        for ((pattern, replacement) in regexFixes) {
            s = s.replace(pattern, replacement)
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    private fun quickButtonCommand(lower: String): String? {
        return when {
            lower.contains("skip ad") || lower.contains("skip karo") || lower == "skip" -> "Skip"
            lower.contains("subscribe kar") || lower.contains("subscribe dab") || lower == "subscribe" -> "Subscribe"
            lower.contains("like maar") || lower.contains("like kar") || lower.contains("like dab") || lower == "like" -> "Like"
            lower.contains("comment khol") || lower.contains("comments dikhao") || lower.contains("comment dab") -> "Comment"
            lower.contains("share dab") || lower.contains("share kar") -> "Share"
            lower.contains("send kar") || lower.contains("send dab") || lower.contains("bhej de") || lower.contains("bhej do") -> "Send"
            lower.contains("follow kar") || lower.contains("follow dab") -> "Follow"
            lower.contains("allow kar") || lower.contains("allow dab") -> "Allow"
            lower.contains("accept kar") -> "Accept"
            lower.contains("ok kar") || lower.contains("okay kar") || lower.contains("ok dab") -> "OK"
            lower.contains("done dab") || lower.contains("done kar") -> "Done"
            lower.contains("save kar") || lower.contains("save dab") -> "Save"
            lower.contains("close kar") || lower.contains("cancel kar") || lower.contains("dismiss kar") ->
                if (lower.contains("cancel")) "Cancel" else "Close"
            lower == "pause" || lower.contains("pause kar") -> "Pause"
            lower == "play" || lower.contains("play kar") -> "Play"
            else -> null
        }
    }

    private fun normalizeOrdinal(target: String): String {
        val l = target.lowercase(Locale.ROOT)
        return when {
            l == "pehla" || l == "pahla" || l == "1st" || l == "first" -> "first"
            l == "doosra" || l == "dusra" || l == "2nd" || l == "second" -> "second"
            l == "teesra" || l == "tisra" || l == "3rd" || l == "third" -> "third"
            l == "chautha" || l == "4th" || l == "fourth" -> "fourth"
            else -> target
        }
    }

    private fun resolveAppAlias(name: String): String {
        return when (name.lowercase(Locale.ROOT).trim()) {
            "yt" -> "YouTube"
            "yt studio", "youtube studio" -> "YouTube Studio"
            "yt music", "youtube music" -> "YouTube Music"
            "wp" -> "WhatsApp"
            "insta" -> "Instagram"
            "fb" -> "Facebook"
            "cam" -> "Camera"
            "calc" -> "Calculator"
            "ps" -> "Play Store"
            "google" -> "Google"
            "capcut", "kaipakat", "kaip kat", "kap kat", "kapkat" -> "CapCut"
            "bgmi", "bijiemaiaee", "bijiemaee", "bijiemai" -> "BGMI"
            "pubg" -> "PUBG"
            "free fire" -> "Free Fire"
            "vn" -> "VN"
            "kinemaster" -> "KineMaster"
            "snapseed" -> "Snapseed"
            "picsart" -> "PicsArt"
            else -> name
        }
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
