package com.example.core

import com.example.data.local.ParserEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/**
 * Zero-lag, strictly on-device Hinglish / Hindi / English conversational brain,
 * math & unit solver, joke/tip generator, and chained multi-step command splitter.
 */
object HinglishAssistantBrain {

    @Volatile
    var lastOpenedApp: String? = null

    private val jokes = listOf(
        "Teacher: Beta tum late kyun aaye? Student: Mam, board pe likha tha 'School ahead, go slow'!",
        "Ek dost bola: Yaar phone hang ho raha hai. Dusra bola: Rassi se latka de, aur hang nahi hoga!",
        "Wi-Fi band hua toh insaan ko yaad aaya ki ghar mein log bhi rehte hain — bahut acche log hain!",
        "Boss: Tumhari English strong hai? Candidate: Yes sir, main Hindi bhi English keyboard se likhta hoon!",
    )
    private var jokeIndex = 0

    private val tips = listOf(
        "Apna focus ek cheez par rakho — chhote daily steps hi bada result laate hain.",
        "Har kaam perfect shuru karna zaroori nahi, bas shuru karna zaroori hai!",
        "Phone ko 20% se 80% ke beech charge rakhne se battery health zyada time tak acchi rehti hai.",
    )
    private var tipIndex = 0

    /**
     * Splits natural chained commands like:
     * "YouTube kholo aur funny cats search karo"
     * "click Search and type biryani"
     */
    fun splitChainedSteps(raw: String, engine: ParserEngine): List<String> {
        if (engine != ParserEngine.OPERATOR_AGENT) return listOf(raw.trim())
        val trimmed = raw.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.startsWith("type ") || lower.startsWith("likho ") || lower.startsWith("write ") ||
            lower.startsWith("search ") || lower.startsWith("play ") || lower.startsWith("google ")
        ) {
            return listOf(trimmed)
        }
        val parts = trimmed.split(
            Regex("""\s+(?:aur\s+phir|aur\s+fir|and\s+then|uske\s+baad|aur|and|then|phir|fir|और)\s+""", RegexOption.IGNORE_CASE)
        )
            .map { it.trim() }
            .filter { it.length >= 2 }
        if (parts.size !in 2..3) return listOf(trimmed)
        // Only treat as chained commands if EVERY trailing part clearly contains an action verb
        val actionHint = Regex("""(?i)\b(open|kholo|khol|खोल|ओपन|search|सर्च|खोज|ढूंढ|play|bajao|chalao|चलाओ|click|tap|dabao|दबाओ|scroll|स्क्रॉल|neeche|upar|नीचे|ऊपर|type|likho|लिखो|back|home|like|subscribe|skip|alarm|timer|torch|silent|volume)\b""")
        val allHaveAction = parts.drop(1).all { actionHint.containsMatchIn(it) }
        return if (allHaveAction) parts else listOf(trimmed)
    }

    /**
     * Produces natural, warm Hinglish (or crisp Lite) conversational replies when input isn't a device action.
     */
    fun respondConversational(raw: String, engine: ParserEngine, batteryPercent: Int): String? {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return null

        val lite = engine == ParserEngine.LOCAL_FAST

        // Stop speaking / quiet
        if (lower in listOf(
                "chup", "chup raho", "chup ho ja", "stop talking", "stop listening",
                "ruk jao", "bas", "bas kar", "shant", "be quiet", "sunna band",
                "mic band", "माइक बंद", "चुप रहो", "रुक जाओ", "सुनना बंद",
            )
        ) {
            return if (lite) "Stopped." else "Theek hai, ruk gaya hoon."
        }

        // Math calculator ("25 + 48", "18% of 1500", "square root of 144")
        solveMath(lower)?.let { answer ->
            return if (lite) answer else "Iska jawab hai $answer."
        }

        // Unit conversion ("5 km in miles", "30 c to f", "70 kg in lbs", "100 cm in inches")
        convertUnit(lower)?.let { answer ->
            return if (lite) answer else "Ye lagbhag $answer hota hai."
        }

        // Greetings
        if (Regex("""^(hi+|hello+|hey+|hlo|namaste|namaskar|salam|salaam|assalam|good morning|good afternoon|good evening|good night|नमस्ते|हैलो|हेलो|सलाम)(\s+.*)?$""").matches(lower)) {
            return when {
                lower.contains("good morning") -> if (lite) "Good morning!" else "Good morning! Aaj kya kaam karun — koi app kholun ya kuch search karun?"
                lower.contains("good night") -> if (lite) "Good night!" else "Good night! Chahiye toh subah ka alarm ya night silent mode laga doon?"
                lower.contains("hello") || lower.contains("hi") || lower.contains("hey") || lower.contains("hlo") || lower.contains("हैलो") || lower.contains("हेलो") ->
                    if (lite) "Ready. Say a command." else "Haan bhai, hello! Main MACdive hoon — boliye kya kholna hai, search karna hai, ya scroll karna hai?"
                else -> if (lite) "Hello! Ready." else "Namaste! Boliye, phone mein kya control karun?"
            }
        }

        // Everyday Hinglish casual check-ins
        if (lower.contains("kaise ho") || lower.contains("kya haal") || lower.contains("how are you") ||
            lower.contains("kaisi ho") || lower.contains("kya scene") || lower.contains("kya chal raha") ||
            lower.contains("kya kar raha") || lower.contains("kya kar rahe") || lower.contains("कैसे हो") || lower.contains("क्या हाल")
        ) {
            return if (lite) "Ready!" else "Sab badhiya chal raha hai bhai! Battery $batteryPercent% hai. Bolo kya kaam karun?"
        }

        if (lower.contains("sun na") || lower == "suno" || lower == "सुनो" || lower == "arey" || lower == "yaar" || lower.contains("ek kaam kar")) {
            return if (lite) "Yes?" else "Haan bolo bhai, sun raha hoon! Kya karna hai?"
        }

        if (lower in listOf("acha", "accha", "thik hai", "theek hai", "sahi hai", "ok", "okay", "samajh gaya", "han", "haan", "हाँ", "हां", "ठीक है", "अच्छा")) {
            return if (lite) "Got it." else "Sahi hai! Koi aur kaam ho toh seedha bolo."
        }

        if (lower.contains("mood off") || lower.contains("sad hoon") || lower.contains("tension")) {
            return if (lite) "Stay strong!" else "Arey koi baat nahi bhai, mood fresh karo — bol toh YouTube pe gaana laga doon ya ek mast joke sunaun?"
        }

        if (lower.contains("gaana sunna") || lower.contains("gana sunna") || lower.contains("music sunna")) {
            return if (lite) "Say: YouTube play song" else "Bolo kaunsa gaana? Jaise 'YouTube pe Arijit Singh chalao'!"
        }

        if (lower.contains("video dekhna")) {
            return if (lite) "Say: YouTube kholo" else "Bolo kaunsi video dekhni hai? Main YouTube khol ke search kar dunga."
        }

        // Identity / capabilities
        if (lower.contains("tum kaun") || lower.contains("who are you") || lower.contains("tera naam") || lower.contains("your name")) {
            return if (lite) "I am MACdive." else "Main MACdive hoon — aapka privacy-first local voice assistant. Voice se apps kholna, live cursor se buttons tap karna, likhna, scroll karna, aur screen padhna — sab on-device karta hoon!"
        }

        // Gratitude
        if (lower.contains("thank") || lower.contains("shukriya") || lower.contains("dhanyawad") || lower == "thanks" || lower == "thx") {
            return if (lite) "Welcome!" else "Koi baat nahi bhai! Jab bhi zaroorat ho, bas mic tap karke bol dena."
        }

        // Compliments
        if (lower in listOf("nice", "mast", "awesome", "great", "badhiya", "bahut accha", "good job", "cool", "shabash", "op", "zabardast")) {
            return if (lite) "Thanks!" else "Shukriya! Aur kuch control karna ho toh seedha bolo."
        }

        // Joke
        if (lower.contains("joke") || lower.contains("chutkula") || lower.contains("hasao") || lower.contains("funny")) {
            val j = jokes[jokeIndex % jokes.size]
            jokeIndex++
            return j
        }

        // Motivation / Tip / Bore
        if (lower.contains("motivate") || lower.contains("motivation") || lower.contains("tip") || lower.contains("bore ho raha") || lower == "bored") {
            val t = tips[tipIndex % tips.size]
            tipIndex++
            return t
        }

        // Day / Today
        if (lower.contains("kaunsa din") || lower.contains("what day")) {
            val day = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.getDefault()).format(Date())
            return if (lite) day else "Aaj $day hai."
        }

        // Follow-up about last opened app
        if (lower.contains("kaunsa app") && lower.contains("khola")) {
            val app = lastOpenedApp
            return if (app != null) "Abhi last maine $app khola tha." else "Abhi tak koi app launch nahi kiya hai."
        }

        // Bye
        if (lower in listOf("bye", "goodbye", "alvida", "chalta hoon")) {
            return if (lite) "Bye!" else "Bye! Jab bhi bulaana ho, floating mic ya app se bol dena."
        }

        return null
    }

    private fun solveMath(lower: String): String? {
        // Percentage: "18% of 1500" or "18 percent of 1500"
        Regex("""(\d+(?:\.\d+)?)\s*(?:%|percent|pratisat)\s*(?:of|ka)\s*(\d+(?:\.\d+)?)""").find(lower)?.let { m ->
            val pct = m.groupValues[1].toDoubleOrNull() ?: return null
            val total = m.groupValues[2].toDoubleOrNull() ?: return null
            return formatNum((pct / 100.0) * total)
        }
        // Square root
        Regex("""(?:sqrt|square root|under root)\s*(?:of)?\s*(\d+(?:\.\d+)?)""").find(lower)?.let { m ->
            val v = m.groupValues[1].toDoubleOrNull() ?: return null
            if (v >= 0) return formatNum(sqrt(v))
        }
        // Basic arithmetic: "25 + 48", "12 * 8", "500 / 4", "90 - 15"
        val normalized = lower
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("multiply by", "*")
            .replace("into", "*")
            .replace(" x ", " * ")
            .replace("divided by", "/")
            .replace("divide by", "/")
        Regex("""(-?\d+(?:\.\d+)?)\s*([+\-*/])\s*(-?\d+(?:\.\d+)?)""").find(normalized)?.let { m ->
            val a = m.groupValues[1].toDoubleOrNull() ?: return null
            val op = m.groupValues[2]
            val b = m.groupValues[3].toDoubleOrNull() ?: return null
            val res = when (op) {
                "+" -> a + b
                "-" -> a - b
                "*" -> a * b
                "/" -> if (b != 0.0) a / b else return "Zero se divide nahi ho sakta."
                else -> return null
            }
            return formatNum(res)
        }
        return null
    }

    private fun convertUnit(lower: String): String? {
        Regex("""(-?\d+(?:\.\d+)?)\s*(km|kilometer|miles?|m|meter|cm|inch|inches|kg|kilo|lb|lbs|pound|c|celsius|f|fahrenheit)\s*(?:to|in|into|mein)\s*(km|kilometer|miles?|m|meter|cm|inch|inches|kg|kilo|lb|lbs|pound|c|celsius|f|fahrenheit)""")
            .find(lower)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull() ?: return null
                val from = m.groupValues[2]
                val to = m.groupValues[3]
                val result = when {
                    from.startsWith("km") && to.startsWith("mile") -> "${formatNum(v * 0.621371)} miles"
                    from.startsWith("mile") && to.startsWith("km") -> "${formatNum(v * 1.60934)} km"
                    from.startsWith("cm") && to.startsWith("inch") -> "${formatNum(v / 2.54)} inches"
                    from.startsWith("inch") && to.startsWith("cm") -> "${formatNum(v * 2.54)} cm"
                    (from == "kg" || from == "kilo") && (to.startsWith("lb") || to == "pound") -> "${formatNum(v * 2.20462)} lbs"
                    (from.startsWith("lb") || from == "pound") && (to == "kg" || to == "kilo") -> "${formatNum(v / 2.20462)} kg"
                    (from == "c" || from == "celsius") && (to == "f" || to == "fahrenheit") -> "${formatNum(v * 9 / 5 + 32)} °F"
                    (from == "f" || from == "fahrenheit") && (to == "c" || to == "celsius") -> "${formatNum((v - 32) * 5 / 9)} °C"
                    from.startsWith("km") && to.startsWith("m") && !to.startsWith("mile") -> "${formatNum(v * 1000)} meters"
                    from.startsWith("m") && !from.startsWith("mile") && to.startsWith("km") -> "${formatNum(v / 1000)} km"
                    else -> return null
                }
                return result
            }
        return null
    }

    private fun formatNum(value: Double): String {
        return if (value % 1.0 == 0.0) {
            value.toLong().toString()
        } else {
            String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
        }
    }
}
