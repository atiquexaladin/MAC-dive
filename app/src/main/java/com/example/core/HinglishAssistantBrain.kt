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

    @Volatile
    private var lastFallbackIndex = -1

    private data class KnowledgeItem(
        val topic: String,
        val keywords: List<String>,
        val hinge: String,
        val hindi: String,
        val english: String,
        val hingeSimple: String,
        val hindiSimple: String,
        val englishSimple: String,
    )

    private val techKnowledge = listOf(
        KnowledgeItem(
            topic = "RAM",
            keywords = listOf("ram", "रैम", "random access memory"),
            hinge = "RAM (Random Access Memory) phone ki short-term working memory hoti hai. Jo apps abhi khule hote hain unka data RAM mein rehta hai taaki phone fast switch kare. Zyada RAM hone se multitasking smooth rehti hai, aur app band karne ya restart karne par RAM free ho jati hai.",
            hindi = "RAM (Random Access Memory) फोन की अस्थायी वर्किंग मेमोरी होती है। जो ऐप्स अभी खुले रहते हैं उनका डेटा RAM में रहता है ताकि फोन तेज़ी से काम करे। जितनी ज़्यादा RAM होगी, एक साथ कई ऐप्स चलाना उतना ही स्मूथ होगा।",
            english = "RAM (Random Access Memory) is your phone's fast, temporary working memory. It holds data for apps you're actively using so switching stays smooth. More RAM helps multitasking, and closing apps or restarting frees it up.",
            hingeSimple = "Seedhi bhasha mein: RAM ek desk ki tarah hai — jis kaam (app) pe abhi kaam kar rahe ho woh desk pe rakha rehta hai. Bada desk (zyada RAM) ho toh ek saath zyada cheezein bina rukawat khul sakti hain.",
            hindiSimple = "आसान भाषा में: RAM एक मेज़ जैसी है — जो ऐप अभी चल रहा है, वह मेज़ पर रखा रहता है। मेज़ जितनी बड़ी (ज़्यादा RAM) होगी, उतने ज़्यादा ऐप बिना रुके चलेंगे।",
            englishSimple = "Think of RAM like a desk: apps you're using right now sit on top for instant access. A bigger desk (more RAM) lets you keep more things open without slowing down.",
        ),
        KnowledgeItem(
            topic = "STORAGE",
            keywords = listOf("storage", "rom", "स्टोरेज", "internal storage", "disk space", "memory card"),
            hinge = "Storage (ROM) phone ki permanent memory hoti hai jahan aapke apps, photos, videos, aur downloaded files save rehti hain — phone band karne ke baad bhi. RAM speed ke liye hoti hai, aur Storage data save rakhne ke liye.",
            hindi = "Storage (ROM) फोन की स्थायी मेमोरी होती है जहाँ आपके ऐप्स, फोटो, वीडियो और डाउनलोड की गई फाइलें सेव रहती हैं। फोन बंद होने पर भी यह डेटा सुरक्षित रहता है।",
            english = "Storage (ROM) is your phone's permanent space where apps, photos, videos, and downloaded files live even after a restart. RAM handles active speed, while storage holds your saved data.",
            hingeSimple = "Simple way mein: Storage ek almirah hai jisme sab photos, videos aur apps hamesha ke liye rakhe jaate hain. Agar almirah bhar jaye toh phone slow ho sakta hai.",
            hindiSimple = "आसान भाषा में: Storage एक अलमारी है जिसमें फोटो, वीडियो और ऐप्स हमेशा के लिए रखे जाते हैं। अलमारी भर जाए तो फोन धीमा होने लगता है।",
            englishSimple = "Think of storage as a closet where all your apps, photos, and files stay permanently. When the closet gets too full, your phone starts to slow down.",
        ),
        KnowledgeItem(
            topic = "CPU",
            keywords = listOf("cpu", "processor", "chipset", "snapdragon", "mediatek", "dimensity", "प्रोसेसर"),
            hinge = "CPU (Processor) phone ka dimaag hota hai. Har tap, app launch, calculation aur video playback CPU process karta hai. Zyada efficient processor hone se phone tez chalta hai aur battery bhi kam khatam hoti hai.",
            hindi = "CPU (प्रोसेसर) फोन का दिमाग होता है। हर टैप, ऐप खोलना, और कैलकुलेशन यही करता है। अच्छा प्रोसेसर फोन को तेज़ और बैटरी-एफिशिएंट बनाता है।",
            english = "The CPU (processor) is your phone's brain. It handles every tap, app launch, and calculation. A stronger, newer chip gives smoother performance and better battery efficiency.",
            hingeSimple = "Seedhe shabdon mein: CPU phone ka engine hai — jitna badhiya engine, utni smooth speed aur kam hanging.",
            hindiSimple = "सरल भाषा में: CPU फोन का इंजन है — जितना बेहतर इंजन, उतनी तेज़ स्पीड।",
            englishSimple = "Simply put, the CPU is the engine of your phone — a better engine runs everything faster and cooler.",
        ),
        KnowledgeItem(
            topic = "GPU",
            keywords = listOf("gpu", "graphics card", "graphics"),
            hinge = "GPU (Graphics Processing Unit) screen pe graphics, animations, games aur videos render karta hai. Gaming ya heavy video editing mein GPU sabse zyada kaam karta hai.",
            hindi = "GPU (ग्राफिक्स प्रोसेसिंग यूनिट) स्क्रीन पर गेमिंग ग्राफिक्स, एनीमेशन और वीडियो तैयार करता है। भारी गेम और वीडियो एडिटिंग में इसका मुख्य काम होता है।",
            english = "A GPU (Graphics Processing Unit) renders games, animations, and visual effects on your screen. It matters most for 3D gaming and video editing.",
            hingeSimple = "Simple mein: GPU ek artist hai jo screen par har frame aur game ki picture jaldi draw karta hai.",
            hindiSimple = "आसान भाषा में: GPU एक चित्रकार की तरह है जो स्क्रीन पर गेम और वीडियो के हर फ्रेम को तेज़ी से बनाता है।",
            englishSimple = "In short, the GPU is the artist that draws every game frame and smooth animation on your screen.",
        ),
        KnowledgeItem(
            topic = "CACHE",
            keywords = listOf("cache", "कैश", "clear cache"),
            hinge = "Cache apps ka temporary data hota hai jo baar-baar khulne wali images aur files ko jaldi load karne ke liye save rehta hai. Cache clear karne se storage thodi khali ho jaati hai, aur aapka login ya personal data delete nahi hota.",
            hindi = "Cache ऐप्स का अस्थायी डेटा है जो बार-बार खुलने वाली फोटो या फाइलों को तेज़ी से लोड करने में मदद करता है। इसे साफ करने से थोड़ी जगह खाली होती है और आपका ज़रूरी डेटा सुरक्षित रहता है।",
            english = "Cache is temporary app data stored so images and pages load faster next time. Clearing cache frees space safely without deleting your logins or personal files.",
            hingeSimple = "Simple mein: Cache ek rough notebook hai jisme app jaldi access wali cheezein likh kar rakhta hai. Saaf karne par koi zaroori cheez nahi jaati.",
            hindiSimple = "आसान भाषा में: Cache एक रफ कॉपी है ताकि ऐप जल्दी खुले। इसे साफ करने से आपका कोई ज़रूरी डेटा नहीं मिटता।",
            englishSimple = "Think of cache as a scratchpad apps use to open faster. Clearing it removes leftovers safely.",
        ),
        KnowledgeItem(
            topic = "BATTERY",
            keywords = listOf("battery health", "fast charging", "charging", "battery backup", "बैटरी हेल्थ", "फास्ट चार्जिंग"),
            hinge = "Battery health batata hai ki phone ki battery original capacity ke muqable kitna charge hold kar paati hai. 20%–80% charge rakhna aur overheating se bachana battery life lambi rakhta hai. Fast charging safe hoti hai jab original charger aur thandi jagah use karo.",
            hindi = "Battery health बताती है कि आपकी बैटरी नई जैसी कितनी क्षमता बचा पाए है। फोन को 20%–80% के बीच चार्ज रखने और ज़्यादा गर्म होने से बचाने से बैटरी लंबे समय तक अच्छी रहती है।",
            english = "Battery health measures how much charge your battery can hold compared to when it was new. Keeping it between 20% and 80% and avoiding heat slows down wear.",
            hingeSimple = "Seedhi baat: Garmi battery ki sabse badi dushman hai. 20–80% charge rakho toh battery zyada saal chalti hai.",
            hindiSimple = "सीधी बात: ज़्यादा गर्मी बैटरी को जल्दी खराब करती है। 20–80% चार्ज रखना सबसे अच्छा होता है।",
            englishSimple = "Heat is the main enemy of batteries. Moderate charging between 20% and 80% keeps it healthy longer.",
        ),
        KnowledgeItem(
            topic = "WIFI",
            keywords = listOf("wi-fi", "wifi", "वाईफाई", "hotspot", "हॉटस्पॉट"),
            hinge = "Wi-Fi radio waves se aapke phone ko router ke zariye bina wire internet se jodta hai. Mobile data ke muqable Wi-Fi usually zyada stable aur battery-friendly hota hai.",
            hindi = "Wi-Fi रेडियो तरंगों के ज़रिए आपके फोन को बिना तार के राउटर और इंटरनेट से जोड़ता है। यह आमतौर पर मोबाइल डेटा से ज़्यादा स्थिर और कम बैटरी खाने वाला होता है।",
            english = "Wi-Fi connects your phone to a local router wirelessly using radio waves for fast internet, typically using less battery than cellular data.",
            hingeSimple = "Simple mein: Wi-Fi ghar ya office ka wireless internet hai jo SIM data ki jagah router se aata hai.",
            hindiSimple = "आसान भाषा में: Wi-Fi बिना तार का इंटरनेट है जो सिम डेटा की बजाय राउटर से मिलता है।",
            englishSimple = "Simply, Wi-Fi gives your phone wireless internet from a router instead of your SIM plan.",
        ),
        KnowledgeItem(
            topic = "5G",
            keywords = listOf("5g", "4g", "network band", "volte"),
            hinge = "5G paanchvi generation ka mobile network hai. Isme 4G ke muqable speed kaafi zyada aur latency (delay) kam hoti hai. Agar area mein 5G signal weak ho toh battery bachane ke liye 4G/Auto mode behtar rehta hai.",
            hindi = "5G पांचवीं पीढ़ी का मोबाइल नेटवर्क है, जिसमें 4G की तुलना में तेज़ डाउनलोड स्पीड और कम देरी (लैटेंसी) मिलती है। कमज़ोर सिग्नल वाले इलाके में 4G बैटरी बचाने में मदद करता है।",
            english = "5G is fifth-generation cellular technology offering faster speeds and lower latency than 4G. If 5G signal is weak indoors, switching to 4G saves battery.",
            hingeSimple = "Simple mein: 5G ek highway hai — data gaadiyon ki tarah 4G se kahin tez aata-jaata hai.",
            hindiSimple = "आसान भाषा में: 5G एक चौड़ा हाईवे है जिस पर इंटरनेट डेटा 4G से कहीं तेज़ी से चलता है।",
            englishSimple = "Think of 5G as a wider, faster highway for your internet data compared to 4G.",
        ),
        KnowledgeItem(
            topic = "BLUETOOTH",
            keywords = listOf("bluetooth", "ब्लूटूथ"),
            hinge = "Bluetooth short-range wireless tech hai jo earbuds, smartwatch, speaker ya car system ko bina cable phone se jodta hai (generally ~10 meter range).",
            hindi = "Bluetooth कम दूरी की वायरलेस तकनीक है जिससे ईयरबड्स, स्मार्टवॉच या स्पीकर बिना केबल के फोन से जुड़ते हैं।",
            english = "Bluetooth is short-range wireless tech (around 10 meters) used to pair earbuds, smartwatches, speakers, and car audio without cables.",
            hingeSimple = "Simple mein: Bluetooth do paas ke devices ko bina wire connect karne ka tarika hai.",
            hindiSimple = "आसान भाषा में: Bluetooth दो पास के डिवाइस को बिना तार जोड़ने की सुविधा है।",
            englishSimple = "It's simply a short-range wireless link between your phone and nearby gadgets.",
        ),
        KnowledgeItem(
            topic = "VPN",
            keywords = listOf("vpn", "वीपीएन"),
            hinge = "VPN (Virtual Private Network) aapke internet traffic ko encrypt karke ek secure server ke through bhejta hai. Public Wi-Fi pe privacy aur security ke liye VPN kaafi kaam aata hai.",
            hindi = "VPN (Virtual Private Network) आपके इंटरनेट डेटा को एन्क्रिप्ट करके सुरक्षित सर्वर से गुज़ारता है, जिससे पब्लिक Wi-Fi पर आपकी प्राइवेसी सुरक्षित रहती है।",
            english = "A VPN (Virtual Private Network) encrypts your internet traffic and routes it through a remote server, improving privacy on public Wi-Fi.",
            hingeSimple = "Simple mein: VPN ek surakshit tunnel hai jisse aapka internet data chhupa kar jaata hai.",
            hindiSimple = "आसान भाषा में: VPN एक सुरक्षित सुरंग जैसी है जिससे आपका इंटरनेट डेटा सुरक्षित होकर निकलता है।",
            englishSimple = "Think of a VPN as a private encrypted tunnel for your internet traffic.",
        ),
        KnowledgeItem(
            topic = "NFC",
            keywords = listOf("nfc", "tap to pay"),
            hinge = "NFC (Near Field Communication) bahot paas (~4 cm) touch karke payment, transit card scan ya quick pairing ke liye use hota hai.",
            hindi = "NFC (Near Field Communication) बहुत पास लाकर टैप-टू-पे पेमेंट और कार्ड स्कैन करने के काम आता है।",
            english = "NFC (Near Field Communication) lets devices exchange small bits of data when tapped a few centimeters apart — mainly used for tap-to-pay.",
            hingeSimple = "Simple mein: Phone machine ke paas touch karo aur payment ya scan ho jaye — wahi NFC hai.",
            hindiSimple = "आसान भाषा में: फोन को मशीन के पास छूकर पेमेंट या स्कैन करना ही NFC है।",
            englishSimple = "Simply tap your phone close to a reader to pay or share — that's NFC.",
        ),
        KnowledgeItem(
            topic = "DISPLAY",
            keywords = listOf("oled", "amoled", "lcd", "refresh rate", "120hz", "90hz", "60hz"),
            hinge = "AMOLED/OLED displays mein har pixel khud light jalata hai, isliye true blacks aur deep colors milte hain. Refresh rate (60Hz/90Hz/120Hz) batata hai ki screen ek second mein kitni baar update hoti hai — 120Hz zyada smooth feel hota hai.",
            hindi = "AMOLED/OLED स्क्रीन में हर पिक्सेल खुद चमकता है जिससे गहरा काला रंग और बेहतर कॉन्ट्रास्ट मिलता है। 90Hz या 120Hz रिफ्रेश रेट स्क्रॉलिंग को ज़्यादा स्मूथ बनाता है।",
            english = "AMOLED/OLED pixels emit their own light for deep blacks and vivid contrast. Refresh rate (60Hz–120Hz) is how many times per second the screen updates — higher looks smoother.",
            hingeSimple = "Simple mein: AMOLED colors aur blacks better deta hai, aur 120Hz scrolling ko makkhan jaisa smooth banata hai.",
            hindiSimple = "आसान भाषा में: AMOLED रंग अच्छे दिखाता है, और 120Hz स्क्रॉलिंग को बहुत स्मूथ बनाता है।",
            englishSimple = "AMOLED gives richer blacks, and a higher refresh rate (90/120Hz) makes scrolling feel silky smooth.",
        ),
        KnowledgeItem(
            topic = "AI",
            keywords = listOf("artificial intelligence", "llm", "ai kya", "what is ai", "machine learning", "ai कैसे", "एआई"),
            hinge = "AI (Artificial Intelligence) aise software systems hain jo data aur patterns seekh kar insaan ki tarah language samajh sakte hain, sawaal jawab de sakte hain aur decisions le sakte hain. MACdive hybrid AI use karta hai — internet pe Cloud AI aur offline pe Local model.",
            hindi = "AI (आर्टिफिशियल इंटेलिजेंस) ऐसी तकनीक है जिसमें कंप्यूटर पैटर्न सीखकर भाषा समझते हैं, सवालों के जवाब देते हैं और काम में मदद करते हैं।",
            english = "AI (Artificial Intelligence) enables software to recognize patterns, understand language, and answer questions. MACdive uses a hybrid approach: cloud AI online and local models offline.",
            hingeSimple = "Simple mein: AI ek smart program hai jo bahut saare examples dekh kar seekhta hai ki baat kaise samjhe aur madad kaise kare.",
            hindiSimple = "आसान भाषा में: AI एक स्मार्ट प्रोग्राम है जो उदाहरणों से सीखकर आपकी बात समझता और मदद करता है।",
            englishSimple = "Think of AI as smart software trained on huge amounts of examples so it can understand language and help solve tasks.",
        ),
        KnowledgeItem(
            topic = "ANDROID",
            keywords = listOf("android", "accessibility service", "एंड्रॉइड"),
            hinge = "Android ek open mobile operating system hai jo apps, permissions, hardware aur UI ko manage karta hai. Accessibility Service safe user-approved permission hai jo MACdive ko screen padhne, scroll aur button tap karne ki capability deti hai.",
            hindi = "Android एक मोबाइल ऑपरेटिंग सिस्टम है जो ऐप्स और फोन के हार्डवेयर को संभालता है। Accessibility Service की अनुमति से MACdive स्क्रीन पढ़कर और बटन टैप करके आपकी मदद करता है।",
            english = "Android is a mobile OS that manages apps, permissions, and hardware safely. With your explicit Accessibility permission, MACdive can read visible controls, scroll, and tap elements.",
            hingeSimple = "Simple mein: Android woh main system hai jo poore phone aur sab apps ko chalata hai.",
            hindiSimple = "आसान भाषा में: Android वह मुख्य सिस्टम है जो आपके पूरे फोन और ऐप्स को चलाता है।",
            englishSimple = "Android is the main operating system running everything on your phone.",
        ),
        KnowledgeItem(
            topic = "CLOUD_LOCAL",
            keywords = listOf("cloud ai", "local model", "offline ai", "gguf", "क्लाउड एआई", "ऑफलाइन एआई"),
            hinge = "Cloud AI (jaise Gemini/OpenAI/Groq) internet pe bade servers pe chalta hai, isliye gehre sawalon aur reasoning mein best hota hai. Local AI (.gguf) seedha aapke phone pe offline chalta hai — zero internet, full privacy!",
            hindi = "Cloud AI इंटरनेट के बड़े सर्वर पर चलता है इसलिए गहरे सवालों में सबसे तेज़ और समझदार होता है। Local AI (.gguf) सीधे आपके फोन में बिना इंटरनेट के चलता है।",
            english = "Cloud AI runs on powerful internet servers for deep reasoning, while a Local AI (.gguf) runs directly on your phone offline for full privacy.",
            hingeSimple = "Simple mein: Cloud AI online genius dost hai, aur Local AI phone ke andar chhupa offline helper.",
            hindiSimple = "आसान भाषा में: Cloud AI ऑनलाइन एक्सपर्ट है, और Local AI फोन के अंदर का ऑफलाइन हेल्पर।",
            englishSimple = "Cloud AI is the online powerhouse; local AI is the private helper living inside your phone.",
        ),
    )

    fun detectTopic(raw: String): String? {
        val lower = raw.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return null
        techKnowledge.firstOrNull { item -> item.keywords.any { lower.contains(it) } }?.let { return it.topic }
        return when {
            lower.contains("storage") || lower.contains("स्टोरेज") || lower.contains("space") -> "STORAGE"
            lower.contains("ram") || lower.contains("रैम") -> "RAM"
            lower.contains("battery") || lower.contains("बैटरी") -> "BATTERY"
            lower.contains("download") || lower.contains("डाउनलोड") || lower.contains("file") || lower.contains("फाइल") -> "FILES"
            else -> null
        }
    }

    fun simplifyLastReply(
        lastTopic: String?,
        lastReply: String?,
        replyLang: ReplyLanguage,
    ): String? {
        val item = lastTopic?.let { t -> techKnowledge.firstOrNull { it.topic == t } }
        if (item != null) {
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI -> item.hindiSimple
                ReplyLanguage.HINGLISH -> item.hingeSimple
                ReplyLanguage.ENGLISH -> item.englishSimple
            }
        }
        val prev = lastReply?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val shortFirst = prev.split(Regex("""(?<=[.।!?])\s+""")).firstOrNull()?.take(160) ?: prev.take(160)
        return when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> "आसान शब्दों में: $shortFirst"
            ReplyLanguage.HINGLISH -> "Seedhi bhasha mein: $shortFirst"
            ReplyLanguage.ENGLISH -> "In simpler words: $shortFirst"
        }
    }

    fun buildOfflineFallback(
        raw: String,
        replyLang: ReplyLanguage,
        hasCloudKey: Boolean,
        hasLocalModel: Boolean,
        cloudError: String? = null,
        providerLabel: String = "Cloud AI",
        modelId: String = "",
    ): String {
        val modelTag = if (modelId.isNotBlank()) " ($modelId)" else ""
        if (hasCloudKey) {
            val shortErr = cloudError?.trim()?.takeIf { it.isNotBlank() }?.take(120) ?: "no response"
            return when (replyLang) {
                ReplyLanguage.HINDI_DEVANAGARI ->
                    "$providerLabel$modelTag से जवाब नहीं मिला ($shortErr)। इंटरनेट कनेक्शन और यही model/key जांचें।"
                ReplyLanguage.ENGLISH ->
                    "$providerLabel$modelTag didn't respond ($shortErr). Check your internet connection and API key."
                ReplyLanguage.HINGLISH ->
                    "$providerLabel$modelTag se response nahi mila ($shortErr). Internet connection aur API key check karein."
            }
        }
        val variants = when (replyLang) {
            ReplyLanguage.HINDI_DEVANAGARI -> listOf(
                "यह सवाल अभी मेरे ऑफलाइन ज्ञान से बाहर है। गहरा जवाब पाने के लिए Settings में AI key जोड़ें या Models में छोटा .gguf मॉडल लोड करें — या फिर कोई फोन काम (RAM, Storage, YouTube, WhatsApp) बताएं।",
                "इस विषय का पूरा जवाब अभी ऑफलाइन उपलब्ध नहीं है। आप इसे थोड़ा और स्पष्ट पूछ सकते हैं, या बेहतर AI जवाब के लिए Cloud API key / Local .gguf मॉडल चालू कर सकते हैं।",
            )
            ReplyLanguage.ENGLISH -> listOf(
                "I can't answer that deeply offline yet. Add a cloud AI key in Settings or load a local .gguf model in Models for full reasoning — or ask me to check RAM, storage, downloads, or open an app.",
                "That needs an active AI model for a reliable answer. Try rephrasing, or enable a cloud key / local .gguf model so I can give you a proper answer.",
            )
            ReplyLanguage.HINGLISH -> listOf(
                "Ye sawaal offline mode mein gehrai se answer karne ke liye AI model chahiye. Settings mein API key daal do ya Models mein .gguf load karo — tab tak main RAM, storage, apps aur general tech sawal turant handle kar sakta hoon.",
                "Iska exact jawab abhi offline nahi mil paya bhai. Thoda aur clear karke pooch lo, ya Cloud API key / Local .gguf enable kar do taaki main full AI ki tarah samjha sakun.",
            )
        }
        val nextIdx = (lastFallbackIndex + 1) % variants.size
        lastFallbackIndex = nextIdx
        return variants[nextIdx]
    }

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
     * Produces natural, language-matched (Hindi Devanagari / Hinglish / English) conversational
     * replies when input isn't a device action.
     */
    fun respondConversational(
        raw: String,
        engine: ParserEngine,
        batteryPercent: Int,
        replyLang: ReplyLanguage = ReplyLanguage.HINGLISH,
    ): String? {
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
            return when {
                lite -> "Stopped."
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "ठीक है, रुक गया हूँ।"
                replyLang == ReplyLanguage.ENGLISH -> "Okay, paused."
                else -> "Theek hai, ruk gaya hoon."
            }
        }

        // Math calculator ("25 + 48", "18% of 1500", "square root of 144")
        solveMath(lower)?.let { answer ->
            return when {
                lite -> answer
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "इसका जवाब $answer है।"
                replyLang == ReplyLanguage.ENGLISH -> "The answer is $answer."
                else -> "Iska jawab hai $answer."
            }
        }

        // Unit conversion ("5 km in miles", "30 c to f", "70 kg in lbs", "100 cm in inches")
        convertUnit(lower)?.let { answer ->
            return when {
                lite -> answer
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "यह लगभग $answer होता है।"
                replyLang == ReplyLanguage.ENGLISH -> "That's about $answer."
                else -> "Ye lagbhag $answer hota hai."
            }
        }

        // Offline tech & everyday knowledge base (avoid hijacking live status queries like "kitni ram hai")
        val isPersonalCheck = lower.contains("mere phone") || lower.contains("my phone") ||
            lower.contains("kitni ") || lower.contains("kitna ") || lower.contains("how much") ||
            lower.contains("bachi") || lower.contains("available") || lower.contains("कितनी") || lower.contains("कितना")
        val isExplainIntent = lower.contains("kya hot") || lower.contains("kya hai") || lower.contains("what is") ||
            lower.contains("meaning") || lower.contains("matlab") || lower.contains("explain") ||
            lower.contains("samjha") || lower.contains("difference") || lower.contains("क्या होत") ||
            lower.contains("क्या है") || lower.contains("मतलब") || lower.contains("समझा")
        if (!isPersonalCheck && (isExplainIntent || lower.split(Regex("""\s+""")).size <= 5)) {
            techKnowledge.firstOrNull { item -> item.keywords.any { lower.contains(it) } }?.let { item ->
                // Avoid matching bare "wifi"/"bluetooth" when user actually asked to turn it on/off
                val actionWords = listOf("on", "off", "band", "chalu", "enable", "disable", "toggle", "open", "settings", "खोल", "बंद", "चालू")
                if (actionWords.none { lower.contains(it) }) {
                    return when (replyLang) {
                        ReplyLanguage.HINDI_DEVANAGARI -> item.hindi
                        ReplyLanguage.HINGLISH -> item.hinge
                        ReplyLanguage.ENGLISH -> item.english
                    }
                }
            }
        }

        // Greetings
        if (Regex("""^(hi+|hello+|hey+|hlo|namaste|namaskar|salam|salaam|assalam|good morning|good afternoon|good evening|good night|नमस्ते|हैलो|हेलो|सलाम)(\s+.*)?$""").matches(lower)) {
            return when {
                lower.contains("good morning") -> when {
                    lite -> "Good morning!"
                    replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "सुप्रभात! आज क्या काम करना है?"
                    replyLang == ReplyLanguage.ENGLISH -> "Good morning! What can I help you with today?"
                    else -> "Good morning! Aaj kya kaam karun — koi app kholun ya kuch search karun?"
                }
                lower.contains("good night") -> when {
                    lite -> "Good night!"
                    replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "शुभ रात्रि! सुबह का अलार्म लगाना हो तो बताइए।"
                    replyLang == ReplyLanguage.ENGLISH -> "Good night! Let me know if you want an alarm set."
                    else -> "Good night! Chahiye toh subah ka alarm ya night silent mode laga doon?"
                }
                else -> when {
                    lite -> "Ready."
                    replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "नमस्ते! बताइए, क्या मदद करूँ?"
                    replyLang == ReplyLanguage.ENGLISH -> "Hey! What would you like me to do?"
                    else -> "Haan bhai, bolo! Kya kholna hai, search karna hai, ya poochna hai?"
                }
            }
        }

        // Everyday check-ins
        if (lower.contains("kaise ho") || lower.contains("kya haal") || lower.contains("how are you") ||
            lower.contains("kaisi ho") || lower.contains("kya scene") || lower.contains("kya chal raha") ||
            lower.contains("कैसे हो") || lower.contains("क्या हाल")
        ) {
            return when {
                lite -> "Ready!"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "सब बढ़िया है! बैटरी $batteryPercent% है। बताइए क्या करना है?"
                replyLang == ReplyLanguage.ENGLISH -> "Doing great! Battery is at $batteryPercent%. How can I help?"
                else -> "Sab badhiya chal raha hai bhai! Battery $batteryPercent% hai. Bolo kya kaam karun?"
            }
        }

        if (lower.contains("sun na") || lower == "suno" || lower == "सुनो" || lower == "arey" || lower == "yaar" || lower.contains("ek kaam kar")) {
            return when {
                lite -> "Yes?"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "हाँ बोलिए, सुन रहा हूँ!"
                replyLang == ReplyLanguage.ENGLISH -> "I'm listening — go ahead!"
                else -> "Haan bolo bhai, sun raha hoon! Kya karna hai?"
            }
        }

        if (lower in listOf("acha", "accha", "thik hai", "theek hai", "sahi hai", "ok", "okay", "samajh gaya", "han", "haan", "हाँ", "हां", "ठीक है", "अच्छा")) {
            return when {
                lite -> "Got it."
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "ठीक है! कोई और काम हो तो बताइए।"
                replyLang == ReplyLanguage.ENGLISH -> "Got it! Let me know if you need anything else."
                else -> "Sahi hai! Koi aur kaam ho toh seedha bolo."
            }
        }

        if (lower.contains("mood off") || lower.contains("sad hoon") || lower.contains("tension")) {
            return when {
                lite -> "Stay strong!"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "कोई बात नहीं, थोड़ा हल्का महसूस कीजिए — बोलें तो कोई अच्छा गाना या जोक सुनाऊँ?"
                replyLang == ReplyLanguage.ENGLISH -> "Sorry you're feeling down — want me to play some music or tell a joke?"
                else -> "Arey koi baat nahi bhai, mood fresh karo — bol toh YouTube pe gaana laga doon ya ek mast joke sunaun?"
            }
        }

        if (lower.contains("gaana sunna") || lower.contains("gana sunna") || lower.contains("music sunna")) {
            return if (lite) "Say: YouTube play song" else "Bolo kaunsa gaana? Jaise 'YouTube pe Arijit Singh chalao'!"
        }

        if (lower.contains("video dekhna")) {
            return if (lite) "Say: YouTube kholo" else "Bolo kaunsi video dekhni hai? Main YouTube khol ke search kar dunga."
        }

        // Identity / capabilities
        if (lower.contains("tum kaun") || lower.contains("who are you") || lower.contains("tera naam") || lower.contains("your name") || lower.contains("तुम कौन")) {
            return when {
                lite -> "I am MACdive."
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "मैं MACdive हूँ — आपका हिंदी, Hinglish और English बोलने वाला स्मार्ट असिस्टेंट।"
                replyLang == ReplyLanguage.ENGLISH -> "I'm MACdive, your voice-enabled personal AI assistant for answers and safe phone control."
                else -> "Main MACdive hoon — aapka voice AI assistant jo sawal jawab bhi deta hai aur phone bhi safely control karta hai."
            }
        }

        // Gratitude
        if (lower.contains("thank") || lower.contains("shukriya") || lower.contains("dhanyawad") || lower == "thanks" || lower == "thx" || lower.contains("धन्यवाद") || lower.contains("शुक्रिया")) {
            return when {
                lite -> "Welcome!"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "कोई बात नहीं! कभी भी ज़रूरत हो तो बताइए।"
                replyLang == ReplyLanguage.ENGLISH -> "You're welcome! Anytime you need help, just ask."
                else -> "Koi baat nahi bhai! Jab bhi zaroorat ho, bas bol dena."
            }
        }

        // Compliments
        if (lower in listOf("nice", "mast", "awesome", "great", "badhiya", "bahut accha", "good job", "cool", "shabash", "op", "zabardast", "बढ़िया", "मस्त")) {
            return when {
                lite -> "Thanks!"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "शुक्रिया! और कोई काम हो तो बताइए।"
                replyLang == ReplyLanguage.ENGLISH -> "Glad that helped! What's next?"
                else -> "Shukriya! Aur kuch poochna ya control karna ho toh seedha bolo."
            }
        }

        // Joke
        if (lower.contains("joke") || lower.contains("chutkula") || lower.contains("hasao") || lower.contains("funny") || lower.contains("जोक") || lower.contains("चुटकुला")) {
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
        if (lower.contains("kaunsa din") || lower.contains("what day") || lower.contains("कौन सा दिन")) {
            val day = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.getDefault()).format(Date())
            return when {
                lite -> day
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "आज $day है।"
                replyLang == ReplyLanguage.ENGLISH -> "Today is $day."
                else -> "Aaj $day hai."
            }
        }

        // Follow-up about last opened app
        if (lower.contains("kaunsa app") && lower.contains("khola")) {
            val app = lastOpenedApp
            return if (app != null) "Abhi last maine $app khola tha." else "Abhi tak koi app launch nahi kiya hai."
        }

        // Bye
        if (lower in listOf("bye", "goodbye", "alvida", "chalta hoon", "बाय", "अलविदा")) {
            return when {
                lite -> "Bye!"
                replyLang == ReplyLanguage.HINDI_DEVANAGARI -> "अलविदा! जब भी बुलाना हो, बोल देना।"
                replyLang == ReplyLanguage.ENGLISH -> "Bye! Just call whenever you need me."
                else -> "Bye! Jab bhi bulaana ho, floating mic ya app se bol dena."
            }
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
