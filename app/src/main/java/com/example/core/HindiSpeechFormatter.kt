package com.example.core

import com.example.data.local.VoiceLanguage
import java.util.Locale

/**
 * Converts replies into crisp Devanagari Hindi (keeping English app names/queries intact)
 * whenever the selected TTS voice is Hindi (hi-IN).
 *
 * Google's hi-IN neural TTS voices sound dramatically more natural, smooth, and clear
 * with Devanagari script than with Romanized Hinglish words like "kholo" or "aaya".
 */
object HindiSpeechFormatter {

    fun isHindiVoice(language: VoiceLanguage): Boolean =
        language == VoiceLanguage.HINDI || language == VoiceLanguage.AUTO_HINGLISH

    fun formatForTts(rawText: String, language: VoiceLanguage): String {
        val text = rawText.trim()
        if (text.isEmpty() || !isHindiVoice(language)) return text

        // Fast direct mappings for common device/cursor/parser replies
        val directReplacements: List<Pair<Regex, (MatchResult) -> String>> = listOf(
            Regex("""(?i)^Opening\s+(.+?)\.?$""") to { m -> "${m.groupValues[1]} खोल रहा हूँ।" },
            Regex("""(?i)^Searching YouTube for\s+"?(.+?)"?\.?$""") to { m -> "YouTube पर ${m.groupValues[1]} सर्च कर रहा हूँ।" },
            Regex("""(?i)^Opening YouTube results for\s+"?(.+?)"?\.?$""") to { m -> "YouTube पर ${m.groupValues[1]} के रिज़ल्ट खोल रहा हूँ।" },
            Regex("""(?i)^Searching Google for\s+"?(.+?)"?\.?$""") to { m -> "Google पर ${m.groupValues[1]} सर्च कर रहा हूँ।" },
            Regex("""(?i)^Opening Maps(?: in browser)? for\s+"?(.+?)"?\.?$""") to { m -> "Maps पर ${m.groupValues[1]} का रास्ता खोल रहा हूँ।" },
            Regex("""(?i)^Couldn't find\s+"?(.+?)"?\s+installed on this phone\.?$""") to { m -> "${m.groupValues[1]} ऐप फोन में नहीं मिला।" },
            Regex("""(?i)^Couldn't find\s+"?(.+?)"?\s+on the current screen\.?$""") to { m -> "स्क्रीन पर ${m.groupValues[1]} नहीं मिला।" },
            Regex("""(?i)^Tapping\s+(.+?)\.?$""") to { m -> "${m.groupValues[1]} दबा रहा हूँ।" },
            Regex("""(?i)^Typing\s+"?(.+?)"?\.?$""") to { m -> "${m.groupValues[1]} लिख रहा हूँ।" },
            Regex("""(?i)^Scroll down\.?$""") to { "नीचे स्क्रॉल कर दिया।" },
            Regex("""(?i)^Scroll up\.?$""") to { "ऊपर स्क्रॉल कर दिया।" },
            Regex("""(?i)^Swipe left\.?$""") to { "बाएँ स्वाइप कर दिया।" },
            Regex("""(?i)^Swipe right\.?$""") to { "दाएँ स्वाइप कर दिया।" },
            Regex("""(?i)^Returning to Home screen\.?$""") to { "होम स्क्रीन पर जा रहा हूँ।" },
            Regex("""(?i)^Navigating Back\.?$""") to { "पीछे जा रहा हूँ।" },
            Regex("""(?i)^Screenshot captured\.?$""") to { "स्क्रीनशॉट ले लिया।" },
            Regex("""(?i)^Opening recent apps\.?$""") to { "रीसेंट ऐप्स खोल रहा हूँ।" },
            Regex("""(?i)^Opening notification shade\.?$""") to { "नोटिफिकेशन खोल रहा हूँ।" },
            Regex("""(?i)^Opening Quick Settings\.?$""") to { "क्विक सेटिंग्स खोल रहा हूँ।" },
            Regex("""(?i)^Locking screen\.?$""") to { "स्क्रीन लॉक कर रहा हूँ।" },
            Regex("""(?i)^Torch turned ON\.?$""") to { "टॉर्च चालू कर दी।" },
            Regex("""(?i)^Torch turned OFF\.?$""") to { "टॉर्च बंद कर दी।" },
            Regex("""(?i)^Media muted\.?$""") to { "आवाज़ म्यूट कर दी।" },
            Regex("""(?i)^Media volume set to maximum\.?$""") to { "वॉल्यूम फुल कर दिया।" },
            Regex("""(?i)^Volume raised to\s+(\d+%)\.?$""") to { m -> "वॉल्यूम ${m.groupValues[1]} कर दिया।" },
            Regex("""(?i)^Volume lowered to\s+(\d+%)\.?$""") to { m -> "वॉल्यूम ${m.groupValues[1]} कर दिया।" },
            Regex("""(?i)^Ringer set to Silent mode\.?$""") to { "फोन साइलेंट मोड पर कर दिया।" },
            Regex("""(?i)^Ringer set to Vibrate mode\.?$""") to { "फोन वाइब्रेट मोड पर कर दिया।" },
            Regex("""(?i)^Ringer set to Normal mode\.?$""") to { "फोन नॉर्मल मोड पर कर दिया।" },
            Regex("""(?i)^Opening\s+(.+?)\s+settings\.?$""") to { m -> "${m.groupValues[1]} सेटिंग्स खोल रहा हूँ।" },
            Regex("""(?i)^Opening Android Settings\.?$""") to { "फोन सेटिंग्स खोल रहा हूँ।" },
            Regex("""(?i)^Timer set for\s+(.+?)\s+on Clock app\.?$""") to { m -> "${m.groupValues[1]} का टाइमर लगा रहा हूँ।" },
            Regex("""(?i)^Alarm set for\s+(.+?)\s+on Clock app\.?$""") to { m -> "${m.groupValues[1]} का अलार्म लगा रहा हूँ।" },
            Regex("""(?i)^Opening dialer for\s+(.+?)\.?$""") to { m -> "${m.groupValues[1]} पर कॉल करने के लिए डायलर खोल रहा हूँ।" },
            Regex("""(?i)^Opening phone dialer\.?$""") to { "फोन डायलर खोल रहा हूँ।" },
            Regex("""(?i)^No text box found on the current screen\.?$""") to { "इस स्क्रीन पर लिखने वाला बॉक्स नहीं मिला।" },
            Regex("""(?i)^Battery abhi\s+(\d+)%\s+(?:aur charge ho rahi hai|hai aur charge ho rahi hai)\.?$""") to { m ->
                "बैटरी अभी ${m.groupValues[1]} प्रतिशत है और चार्ज हो रही है।"
            },
            Regex("""(?i)^Battery abhi\s+(\d+)%\s*(?:hai)?\.?$""") to { m ->
                "बैटरी अभी ${m.groupValues[1]} प्रतिशत है।"
            },
            Regex("""(?i)^Abhi\s+(.+?)\s+ho rahe hain\.?$""") to { m ->
                "अभी ${m.groupValues[1]} हो रहे हैं।"
            },
            Regex("""(?i)^Enable MACdive Voice Control.*$""") to {
                "किसी भी ऐप को कंट्रोल करने के लिए सेटिंग्स में मैकडाइव वॉइस कंट्रोल चालू करें।"
            },
            Regex("""(?i)^Blocked:.*$""") to {
                "सुरक्षा के लिए बैंकिंग और यूपीआई ऐप पर यह एक्शन बंद है।"
            },
            Regex("""(?i)^Live cursor ready\..*$""") to {
                "लाइव कर्सर तैयार है। बोलिए क्या करना है।"
            },
            Regex("""(?i)^Live cursor band kar diya\.?$""") to {
                "लाइव कर्सर बंद कर दिया।"
            },
            Regex("""(?i)^Cursor active hai\.?$""") to {
                "कर्सर चालू है।"
            },
            Regex("""(?i)^Mic band.*$""") to {
                "माइक बंद कर दिया।"
            },
            Regex("""(?i)^Samajh nahi aaya.*$""") to {
                "समझ नहीं आया। कृपया दोबारा बोलें।"
            },
        )
        for ((regex, transform) in directReplacements) {
            regex.find(text)?.let { return transform(it) }
        }

        // Convert common Roman Hinglish words to Devanagari so hi-IN TTS pronounces them naturally
        var out = text
        val wordMap = listOf(
            "nahi" to "नहीं", "nhi" to "नहीं", "nahin" to "नहीं",
            "aaya" to "आया", "aayi" to "आई", "aaye" to "आए",
            "samajh" to "समझ", "samjha" to "समझा", "samjhi" to "समझी",
            "khol" to "खोल", "kholo" to "खोलो", "kholna" to "खोलना", "kholun" to "खोलूँ",
            "band" to "बंद", "chalu" to "चालू", "chalao" to "चलाओ", "chal" to "चल",
            "karo" to "करो", "karna" to "करना", "karke" to "करके", "karen" to "करें",
            "karun" to "करूँ", "raha" to "रहा", "rahi" to "रही", "rahe" to "रहे",
            "hoon" to "हूँ", "hun" to "हूँ", "hai" to "है", "hain" to "हैं", "tha" to "था",
            "thi" to "थी", "theek" to "ठीक", "thik" to "ठीक", "accha" to "अच्छा",
            "acha" to "अच्छा", "badhiya" to "बढ़िया", "bahut" to "बहुत",
            "thoda" to "थोड़ा", "neeche" to "नीचे", "upar" to "ऊपर", "peeche" to "पीछे",
            "wapis" to "वापस", "aage" to "आगे", "abhi" to "अभी", "aaj" to "आज",
            "kal" to "कल", "subah" to "सुबह", "shaam" to "शाम", "raat" to "रात",
            "baje" to "बजे", "bolo" to "बोलो", "boliye" to "बोलिए", "bol" to "बोल",
            "sun" to "सुन", "suno" to "सुनो", "suniye" to "सुनिए", "sunna" to "सुनना",
            "ruk" to "रुक", "ruko" to "रुको", "chup" to "चुप", "shant" to "शांत",
            "bhai" to "भाई", "yaar" to "यार", "haan" to "हाँ", "han" to "हाँ",
            "arey" to "अरे", "kya" to "क्या", "kaise" to "कैसे", "kaunsa" to "कौनसा",
            "kaunsi" to "कौनसी", "kaun" to "कौन", "kahaan" to "कहाँ", "kahan" to "कहाँ",
            "kab" to "कब", "kyun" to "क्यों", "koi" to "कोई", "aur" to "और",
            "ya" to "या", "mein" to "में", "pe" to "पे", "par" to "पर", "ko" to "को",
            "ka" to "का", "ki" to "की", "ke" to "के", "se" to "से", "bhi" to "भी",
            "main" to "मैं", "mera" to "मेरा", "meri" to "मेरी", "mere" to "मेरे",
            "tum" to "तुम", "aap" to "आप", "aapka" to "आपका", "aapki" to "आपकी",
            "batao" to "बताओ", "dikhao" to "दिखाओ", "dikh" to "दिख", "mila" to "मिला",
            "daba" to "दबा", "dabao" to "दबाओ", "likho" to "लिखो", "bhejo" to "भेजो",
            "gaana" to "गाना", "gana" to "गाना", "gaane" to "गाने",
            "shukriya" to "शुक्रिया", "dhanyawad" to "धन्यवाद", "namaste" to "नमस्ते",
            "dobara" to "दोबारा", "phir" to "फिर", "fir" to "फिर", "seedha" to "सीधा",
            "jaise" to "जैसे", "zaroorat" to "ज़रूरत", "zara" to "ज़रा", "kaam" to "काम",
            "baat" to "बात", "jawab" to "जवाब", "lagbhag" to "लगभग", "hota" to "होता",
            "MACdive" to "मैकडाइव", "macdive" to "मैकडाइव",
            "%" to " प्रतिशत",
        )
        // Only apply word map if the string doesn't already contain mostly Devanagari
        val devanagariCount = out.count { it in '\u0900'..'\u097F' }
        val letterCount = out.count { it.isLetter() }.coerceAtLeast(1)
        if (devanagariCount.toFloat() / letterCount < 0.35f) {
            for ((roman, dev) in wordMap) {
                if (roman == "%") {
                    out = out.replace("%", dev)
                } else {
                    out = out.replace(Regex("""(?i)\b${Regex.escape(roman)}\b"""), dev)
                }
            }
        }
        return out.replace(Regex("""\s+"""), " ").trim()
    }

    fun shortUnknownReply(language: VoiceLanguage): String = when (language) {
        VoiceLanguage.HINDI, VoiceLanguage.AUTO_HINGLISH -> "Samajh nahi aaya bhai, dobara bolo."
        else -> "Didn't catch that — please repeat."
    }

    fun listeningStoppedReply(language: VoiceLanguage): String = when (language) {
        VoiceLanguage.HINDI, VoiceLanguage.AUTO_HINGLISH -> "Theek hai, mic band kar diya."
        else -> "Okay, mic stopped."
    }

    fun testSampleText(language: VoiceLanguage): String = when (language) {
        VoiceLanguage.HINDI, VoiceLanguage.AUTO_HINGLISH ->
            "Namaste! Main MACdive hoon. Aapki aawaz se app kholne, search karne aur live cursor se screen control karne ke liye taiyaar hoon."
        else -> "MACdive is ready for hands-free voice control."
    }
}
