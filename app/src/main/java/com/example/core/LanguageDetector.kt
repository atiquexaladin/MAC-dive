package com.example.core

import com.example.data.local.VoiceLanguage
import java.util.Locale

enum class ReplyLanguage {
    HINDI_DEVANAGARI,
    HINGLISH,
    ENGLISH,
}

/**
 * Lightweight, zero-dependency language detector tailored for Indian Hindi, Hinglish,
 * and English speech/text so MACdive replies naturally in the exact language the user used.
 */
object LanguageDetector {

    private val devanagariRange = '\u0900'..'\u097F'

    private val hinglishMarkers = setOf(
        "kya", "hai", "hain", "hoon", "hun", "ho", "nahi", "nhi", "nahin", "mat",
        "khol", "kholo", "kholna", "band", "karo", "kar", "karna", "karke", "karde", "kardo",
        "bhai", "yaar", "arey", "arre", "acha", "accha", "theek", "thik", "sahi", "galat",
        "kaise", "kaisa", "kaisi", "kyun", "kyu", "kahan", "kahaan", "kab", "kaun", "kaunsa", "kaunsi",
        "kitna", "kitni", "kitne", "mera", "meri", "mere", "mujhe", "hum", "tum", "tera", "teri",
        "aap", "aapka", "aapki", "mein", "par", "pe", "wala", "wali", "wale",
        "batao", "bata", "samjha", "samjhao", "samajh", "dikhao", "dikha", "dekho", "dekh",
        "bhejo", "bhej", "likho", "likh", "dabao", "daba", "chalao", "chala", "bajao", "baja",
        "neeche", "upar", "peeche", "wapis", "wapas", "aage", "thoda", "zyada", "kam", "bahut",
        "kal", "aaj", "abhi", "subah", "shaam", "raat", "baje", "waqt", "samay",
        "haan", "han", "toh", "aur", "phir", "fir", "ab", "ye", "yeh", "woh", "wo",
        "iska", "uska", "isko", "usko", "raha", "rahi", "rahe", "tha", "thi", "the",
        "hota", "hoti", "hote", "bachi", "bacha", "chahiye", "matlab", "yaad", "rakh",
        "sun", "suno", "ruk", "ruko", "bas", "chup", "shukriya", "dhanyawad", "namaste",
        "gaon", "gaana", "gana", "gaane", "awaaz", "roshni", "rasta", "dost", "fayde", "nuksan",
        "badhaun", "badhao", "ghatao", "sikhao", "dobara", "seedha", "zaroori", "madad",
    )

    private val englishMarkers = setOf(
        "what", "why", "how", "when", "where", "who", "which", "whose",
        "is", "are", "was", "were", "am", "be", "been", "being",
        "do", "does", "did", "can", "could", "will", "would", "should", "may", "might",
        "the", "this", "that", "these", "those", "with", "from", "about", "into", "over",
        "please", "explain", "tell", "show", "open", "close", "search", "find", "check",
        "give", "write", "make", "help", "meaning", "difference", "simple", "language",
        "storage", "battery", "device", "phone", "screen", "files", "download", "downloaded",
        "yesterday", "today", "tomorrow", "much", "many", "left", "remaining", "available",
        "thank", "thanks", "hello", "hi", "hey", "sorry", "okay", "sure", "mean", "meant",
        "another", "other", "one", "second", "first", "again", "more", "less",
    )

    fun devanagariRatio(text: String): Float {
        if (text.isBlank()) return 0f
        val letters = text.count { it.isLetter() || it in devanagariRange }
        if (letters == 0) return 0f
        val dev = text.count { it in devanagariRange }
        return dev.toFloat() / letters.toFloat()
    }

    /**
     * Detects the natural reply language from the user's utterance and preferred voice setting.
     * - Devanagari Hindi input (or explicit [VoiceLanguage.HINDI]) -> [ReplyLanguage.HINDI_DEVANAGARI]
     * - Explicit English setting with no Hindi markers -> [ReplyLanguage.ENGLISH]
     * - Hinglish markers / mixed Hindi-English -> [ReplyLanguage.HINGLISH]
     * - Pure English utterance -> [ReplyLanguage.ENGLISH]
     */
    fun detect(
        text: String,
        preferredSetting: VoiceLanguage = VoiceLanguage.AUTO_HINGLISH,
    ): ReplyLanguage {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return when (preferredSetting) {
                VoiceLanguage.HINDI -> ReplyLanguage.HINDI_DEVANAGARI
                VoiceLanguage.ENGLISH_IN, VoiceLanguage.ENGLISH_US -> ReplyLanguage.ENGLISH
                VoiceLanguage.AUTO_HINGLISH -> ReplyLanguage.HINGLISH
            }
        }

        val devRatio = devanagariRatio(clean)
        if (devRatio >= 0.25f) {
            return ReplyLanguage.HINDI_DEVANAGARI
        }

        val words = clean.lowercase(Locale.ROOT)
            .split(Regex("""[^\p{L}\p{N}']+"""))
            .filter { it.isNotBlank() }

        val hiScore = words.count { it in hinglishMarkers }
        val enScore = words.count { it in englishMarkers }

        return when {
            hiScore >= 1 && preferredSetting == VoiceLanguage.HINDI -> ReplyLanguage.HINDI_DEVANAGARI
            hiScore >= 1 -> ReplyLanguage.HINGLISH
            enScore >= 1 && hiScore == 0 -> ReplyLanguage.ENGLISH
            preferredSetting == VoiceLanguage.HINDI -> ReplyLanguage.HINDI_DEVANAGARI
            preferredSetting == VoiceLanguage.ENGLISH_IN || preferredSetting == VoiceLanguage.ENGLISH_US -> ReplyLanguage.ENGLISH
            else -> ReplyLanguage.HINGLISH
        }
    }

    fun promptInstruction(replyLanguage: ReplyLanguage): String = when (replyLanguage) {
        ReplyLanguage.HINDI_DEVANAGARI ->
            "Reply naturally in clear, everyday Hindi using Devanagari script (keep technical words/app names like YouTube, RAM, Storage, WhatsApp in English letters if natural, e.g. 'आपके फोन में 3.4 GB RAM खाली है।')."
        ReplyLanguage.HINGLISH ->
            "Reply naturally in warm, everyday conversational Hinglish using Roman/English letters ONLY (e.g. 'Haan bhai, iska seedha matlab ye hai...'). Avoid Devanagari script."
        ReplyLanguage.ENGLISH ->
            "Reply naturally, clearly, and concisely in English."
    }
}
