package com.example.core

import java.util.Locale

/**
 * Fast, zero-dependency Devanagari -> natural Roman Hinglish transliterator.
 *
 * Ensures that voice transcripts (when Android SpeechRecognizer returns Devanagari under hi-IN)
 * and assistant replies ALWAYS display in readable everyday Hinglish (Latin letters),
 * while [HindiSpeechFormatter.formatForTts] handles natural hi-IN voice pronunciation separately.
 */
object HinglishTransliterator {

    private val devanagariRange = '\u0900'..'\u097F'

    fun containsDevanagari(text: String): Boolean = text.any { it in devanagariRange }

    // High-frequency exact Devanagari word/brand replacements for natural Hinglish spelling
    private val exactWordMap: Map<String, String> = mapOf(
        // Apps & tech terms
        "यूट्यूब" to "YouTube",
        "यूटूब" to "YouTube",
        "यू ट्यूब" to "YouTube",
        "व्हाट्सएप" to "WhatsApp",
        "व्हाट्सऐप" to "WhatsApp",
        "वाट्सएप" to "WhatsApp",
        "वॉट्सएप" to "WhatsApp",
        "इंस्टाग्राम" to "Instagram",
        "इंस्टा" to "Insta",
        "फेसबुक" to "Facebook",
        "ट्विटर" to "Twitter",
        "टेलीग्राम" to "Telegram",
        "स्नैपचैट" to "Snapchat",
        "गूगल" to "Google",
        "क्रोम" to "Chrome",
        "जीमेल" to "Gmail",
        "मैप्स" to "Maps",
        "मैप" to "Map",
        "कैमरा" to "Camera",
        "गैलरी" to "Gallery",
        "फोटोज" to "Photos",
        "सेटिंग्स" to "Settings",
        "सेटिंग" to "Settings",
        "स्पॉटिफाई" to "Spotify",
        "स्पोटिफाई" to "Spotify",
        "नेटफ्लिक्स" to "Netflix",
        "अमेज़न" to "Amazon",
        "फ्लिपकार्ट" to "Flipkart",
        "मीशो" to "Meesho",
        "कैपकट" to "CapCut",
        "कैप कट" to "CapCut",
        "कपकट" to "CapCut",
        "बीजीएमआई" to "BGMI",
        "बीजीएमई" to "BGMI",
        "पबजी" to "PUBG",
        "फ्री फायर" to "Free Fire",
        "स्नैपसीड" to "Snapseed",
        "काइनमास्टर" to "KineMaster",
        "पिक्सआर्ट" to "PicsArt",
        "जियो सिनेमा" to "JioCinema",
        "हॉटस्टार" to "Hotstar",
        "पेटीएम" to "Paytm",
        "फोनपे" to "PhonePe",
        "न्यू" to "new",
        "एडिट" to "edit",
        "क्रिएट" to "create",
        "प्रोजेक्ट" to "project",
        "एक्सपोर्ट" to "export",
        "डाउनलोड" to "download",
        "अपलोड" to "upload",
        "अलार्म" to "alarm",
        "टाइमर" to "timer",
        "टॉर्च" to "torch",
        "फ्लैशलाइट" to "flashlight",
        "वाईफाई" to "Wi-Fi",
        "वाई-फाई" to "Wi-Fi",
        "ब्लूटूथ" to "Bluetooth",
        "बैटरी" to "battery",
        "वॉल्यूम" to "volume",
        "ब्राइटनेस" to "brightness",
        "स्क्रीनशॉट" to "screenshot",
        "स्क्रीन" to "screen",
        "कर्सर" to "cursor",
        "माइक" to "mic",
        "म्यूट" to "mute",
        "साइलेंट" to "silent",
        "वाइब्रेट" to "vibrate",
        "नॉर्मल" to "normal",
        "नोटिफिकेशन" to "notification",
        "मैसेज" to "message",
        "कॉल" to "call",
        "वीडियो" to "video",
        "ऑडियो" to "audio",
        "सर्च" to "search",
        "स्क्रॉल" to "scroll",
        "स्वाइप" to "swipe",
        "क्लिक" to "click",
        "टैप" to "tap",
        "टाइप" to "type",
        "बैक" to "back",
        "होम" to "home",
        "नेक्स्ट" to "next",
        "प्रीवियस" to "previous",
        "प्ले" to "play",
        "पॉज" to "pause",
        "स्टॉप" to "stop",
        "ओपन" to "open",
        "ऐप" to "app",
        "ऐप्स" to "apps",
        "बटन" to "button",
        "रील" to "reel",
        "रील्स" to "reels",
        "शॉर्ट्स" to "shorts",
        "सोंग" to "song",
        "सॉन्ग" to "song",
        "सॉन्ग्स" to "songs",
        "म्यूजिक" to "music",
        "ब्रो" to "bro",
        "हैलो" to "hello",
        "हेलो" to "hello",
        "हाय" to "hi",
        "बाय" to "bye",
        "ओके" to "ok",
        "मैकडाइव" to "MACdive",
        "यूपीआई" to "UPI",
        "बैंकिंग" to "banking",
        "ओटीपी" to "OTP",
        "पिन" to "PIN",
        // Natural everyday Hindi words -> exact Hinglish spelling
        "खोलो" to "kholo",
        "खोल" to "khol",
        "खोलना" to "kholna",
        "खोलिए" to "kholiye",
        "खोलूँ" to "kholun",
        "चलाओ" to "chalao",
        "चला" to "chala",
        "बजाओ" to "bajao",
        "बजा" to "baja",
        "गाना" to "gaana",
        "गाने" to "gaane",
        "बंद" to "band",
        "चालू" to "chalu",
        "करो" to "karo",
        "करना" to "karna",
        "करके" to "karke",
        "करें" to "karen",
        "करूँ" to "karun",
        "कर" to "kar",
        "दो" to "do",
        "दें" to "dein",
        "देना" to "dena",
        "रहा" to "raha",
        "रही" to "rahi",
        "रहे" to "rahe",
        "हूँ" to "hoon",
        "हूं" to "hoon",
        "है" to "hai",
        "हैं" to "hain",
        "हो" to "ho",
        "था" to "tha",
        "थी" to "thi",
        "थे" to "the",
        "नहीं" to "nahi",
        "नही" to "nahi",
        "ना" to "na",
        "मत" to "mat",
        "हाँ" to "haan",
        "हां" to "haan",
        "मैं" to "main",
        "मेरा" to "mera",
        "मेरी" to "meri",
        "मेरे" to "mere",
        "मुझे" to "mujhe",
        "तुम" to "tum",
        "तुम्हारा" to "tumhara",
        "आप" to "aap",
        "आपका" to "aapka",
        "आपकी" to "aapki",
        "यह" to "ye",
        "ये" to "ye",
        "वह" to "woh",
        "वो" to "woh",
        "इस" to "is",
        "उस" to "us",
        "उसको" to "usko",
        "इसको" to "isko",
        "क्या" to "kya",
        "क्यों" to "kyun",
        "कैसे" to "kaise",
        "कैसा" to "kaisa",
        "कैसी" to "kaisi",
        "कहाँ" to "kahan",
        "कहां" to "kahan",
        "कब" to "kab",
        "कौन" to "kaun",
        "कौनसा" to "kaunsa",
        "कौनसी" to "kaunsi",
        "कोई" to "koi",
        "कुछ" to "kuch",
        "सब" to "sab",
        "सभी" to "sabhi",
        "बहुत" to "bahut",
        "थोड़ा" to "thoda",
        "ज्यादा" to "zyada",
        "ज़्यादा" to "zyada",
        "कम" to "kam",
        "अच्छा" to "accha",
        "अच्छी" to "acchi",
        "बढ़िया" to "badhiya",
        "ठीक" to "theek",
        "सही" to "sahi",
        "गलत" to "galat",
        "समझ" to "samajh",
        "समझा" to "samjha",
        "आया" to "aaya",
        "आई" to "aayi",
        "आए" to "aaye",
        "नीचे" to "neeche",
        "ऊपर" to "upar",
        "पीछे" to "peeche",
        "आगे" to "aage",
        "बाएँ" to "left",
        "दाएँ" to "right",
        "वापस" to "wapis",
        "अभी" to "abhi",
        "आज" to "aaj",
        "कल" to "kal",
        "सुबह" to "subah",
        "शाम" to "shaam",
        "रात" to "raat",
        "बजे" to "baje",
        "मिनट" to "minute",
        "घंटे" to "ghante",
        "सेकंड" to "second",
        "बोलो" to "bolo",
        "बोलिए" to "boliye",
        "सुनो" to "suno",
        "सुनिए" to "suniye",
        "सुनना" to "sunna",
        "सुन" to "sun",
        "रुको" to "ruko",
        "रुक" to "ruk",
        "चुप" to "chup",
        "शांत" to "shant",
        "बताओ" to "batao",
        "दिखाओ" to "dikhao",
        "देखो" to "dekho",
        "मिला" to "mila",
        "दबाओ" to "dabao",
        "दबा" to "daba",
        "लिखो" to "likho",
        "भेजो" to "bhejo",
        "लगाओ" to "lagao",
        "लगा" to "laga",
        "हटाओ" to "hatao",
        "ढूंढो" to "dhundho",
        "ढूंढ" to "dhundh",
        "खोजो" to "khojo",
        "दोबारा" to "dobara",
        "कृपया" to "please",
        "फिर" to "phir",
        "सीधा" to "seedha",
        "और" to "aur",
        "या" to "ya",
        "में" to "mein",
        "पे" to "pe",
        "पर" to "par",
        "को" to "ko",
        "का" to "ka",
        "की" to "ki",
        "के" to "ke",
        "से" to "se",
        "भी" to "bhi",
        "तो" to "toh",
        "ही" to "hi",
        "वाला" to "wala",
        "वाली" to "wali",
        "वाले" to "wale",
        "भाई" to "bhai",
        "यार" to "yaar",
        "अरे" to "arey",
        "नमस्ते" to "namaste",
        "शुक्रिया" to "shukriya",
        "धन्यवाद" to "dhanyawad",
        "काम" to "kaam",
        "बात" to "baat",
        "पहला" to "pehla",
        "दूसरा" to "doosra",
        "तीसरा" to "teesra",
        "चौथा" to "chautha",
        "फोन" to "phone",
        "फ़ोन" to "phone",
        "नंबर" to "number",
        "आवाज़" to "aawaz",
        "आवाज" to "aawaz",
        "प्रतिशत" to "percent",
        "तैयार" to "taiyaar",
        "ज़रूरी" to "zaroori",
        "मदद" to "madad",
        "जवाब" to "jawab",
        "सुरक्षा" to "suraksha",
        "चाहिए" to "chahiye",
        "जाओ" to "jao",
        "जा" to "ja",
        "गया" to "gaya",
        "गई" to "gayi",
        "गए" to "gaye",
        "दोस्त" to "dost",
        "दोनों" to "dono",
        "परिवार" to "parivar",
        "स्टोरेज" to "storage",
        "मेमोरी" to "memory",
        "रैम" to "RAM",
        "प्रोसेसर" to "processor",
        "फाइल" to "file",
        "फाइलें" to "files",
        "फोल्डर" to "folder",
        "फ़ोल्डर" to "folder",
        "कितना" to "kitna",
        "कितनी" to "kitni",
        "कितने" to "kitne",
        "बची" to "bachi",
        "बचा" to "bacha",
        "खाली" to "khali",
        "भरा" to "bhara",
        "भरी" to "bhari",
        "मतलब" to "matlab",
        "भाषा" to "bhasha",
        "आसान" to "aasaan",
        "सिंपल" to "simple",
        "समझाओ" to "samjhao",
        "समझा" to "samjha",
        "लिखा" to "likha",
        "लिखी" to "likhi",
        "पढ़ो" to "padho",
        "पढ़" to "padh",
        "देखना" to "dekhna",
        "तरीका" to "tareeka",
        "सवाल" to "sawaal",
        "क्योंकि" to "kyunki",
        "इसलिए" to "isliye",
        "जानकारी" to "jaankari",
        "उदाहरण" to "udaaharan",
        "फायदे" to "fayde",
        "नुकसान" to "nuksaan",
        "याद" to "yaad",
        "रखो" to "rakho",
        "रख" to "rakh",
        "बदलो" to "badlo",
        "डिलीट" to "delete",
        "हटाना" to "hataana",
        "खोलकर" to "kholkar",
        "करियर" to "career",
        "कंप्यूटर" to "computer",
        "इंटरनेट" to "internet",
        "नेटवर्क" to "network",
        "सिर्फ" to "sirf",
        "ज़्यादातर" to "zyadatar",
        "प्रकार" to "prakaar",
    )

    private val independentVowels: Map<Char, String> = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee",
        'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au",
        'ऑ' to "o", 'ऍ' to "e",
    )

    private val matras: Map<Char, String> = mapOf(
        'ा' to "a", 'ि' to "i", 'ी' to "i",
        'ु' to "u", 'ू' to "u", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au",
        'ॉ' to "o", 'ॅ' to "e",
    )

    private val consonants: Map<Char, String> = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "ng",
        'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "ny",
        'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
        'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
        'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
        'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'ळ' to "l",
        'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h",
        // Nukta consonants
        'क़' to "q", 'ख़' to "kh", 'ग़' to "gh", 'ज़' to "z", 'ड़' to "r", 'ढ़' to "rh", 'फ़' to "f",
    )

    /**
     * Converts any Devanagari words inside [input] to crisp Roman Hinglish while keeping
     * English words, numbers, URLs, and punctuation intact.
     */
    fun toHinglish(input: String): String {
        if (input.isBlank() || !containsDevanagari(input)) return input

        // Replace Devanagari punctuation first
        val normalized = input
            .replace('।', '.')
            .replace('॥', '.')

        val sb = StringBuilder(normalized.length + 12)
        var i = 0
        while (i < normalized.length) {
            val ch = normalized[i]
            if (ch in devanagariRange) {
                val start = i
                while (i < normalized.length && normalized[i] in devanagariRange) {
                    i++
                }
                val token = normalized.substring(start, i)
                sb.append(convertToken(token))
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s+\."""), ".")
            .trim()
    }

    private fun convertToken(token: String): String {
        exactWordMap[token]?.let { return it }

        val out = StringBuilder(token.length * 2)
        val n = token.length
        var i = 0
        while (i < n) {
            val c = token[i]

            // Handle consonant + nukta combinations cleanly
            val hasNukta = (i + 1 < n && token[i + 1] == '\u093C')
            val consBase = if (hasNukta) {
                when (c) {
                    'क' -> "q"
                    'ख' -> "kh"
                    'ग' -> "gh"
                    'ज' -> "z"
                    'ड' -> "r"
                    'ढ' -> "rh"
                    'फ' -> "f"
                    else -> consonants[c]
                }
            } else {
                consonants[c]
            }

            if (consBase != null) {
                out.append(consBase)
                if (hasNukta) i++
                val next = if (i + 1 < n) token[i + 1] else '\u0000'
                when {
                    next == '\u094D' -> {
                        // Virama / halant: suppress inherent 'a'
                        i++
                    }
                    matras.containsKey(next) -> {
                        out.append(matras[next])
                        i++
                    }
                    next == '\u0902' || next == '\u0901' -> {
                        out.append(if (i + 1 == n - 1) "an" else "n")
                        i++
                    }
                    i + 1 < n -> {
                        // Add inherent 'a' only if not end-of-word (schwa deletion for natural Hinglish)
                        out.append('a')
                    }
                }
            } else if (independentVowels.containsKey(c)) {
                out.append(independentVowels[c])
            } else if (matras.containsKey(c)) {
                out.append(matras[c])
            } else if (c == '\u0902' || c == '\u0901') {
                out.append('n')
            } else if (c == '\u0903') {
                out.append('h')
            } else if (c in '०'..'९') {
                out.append(('0' + (c - '०')))
            }
            i++
        }
        return out.toString().lowercase(Locale.ROOT)
    }
}
