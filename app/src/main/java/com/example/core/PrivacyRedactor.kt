package com.example.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object PrivacyRedactor {

    private val otpRegex = Regex("""(?i)\b(otp|code|pin|mpin|cvv|passcode|password)\s*(?:is|hai|:|=|-)?\s*\d{3,8}\b""")
    private val textPasswordRegex = Regex("""(?i)\b(password|passcode|secret\s*key|api\s*key)\s*(?:is|hai|:|=|-)\s*([^\s,;.]{3,})""")
    private val aadhaarRegex = Regex("""\b\d{4}[\s-]?\d{4}[\s-]?\d{4}\b""")
    private val cardRegex = Regex("""\b(?:\d{4}[\s-]?){3,4}\d{1,4}\b""")
    private val upiPinRegex = Regex("""(?i)\b(upi\s*pin|atm\s*pin)\s*\d{4,6}\b""")

    private val paymentAppKeywords = listOf(
        "phonepe", "phone pe", "gpay", "google pay", "paytm", "bhim", "upi",
        "yono", "sbi", "hdfc", "icici", "kotak", "axis bank", "groww", "zerodha",
        "banking", "bank app", "netbanking", "digilocker", "authenticator"
    )

    private val paymentActionKeywords = listOf(
        "pay", "payment", "bhejo", "bhej do", "transfer", "send money", "rs", "₹",
        "rupee", "rupees", "rupay", "otp", "pin", "mpin", "cvv", "password",
        "card number", "account number", "balance", "aadhaar", "adhar", "withdraw"
    )

    fun isRiskyBankingCommand(raw: String): Boolean {
        val lower = raw.lowercase()
        val hasApp = paymentAppKeywords.any { lower.contains(it) }
        val hasAction = paymentActionKeywords.any { lower.contains(it) }
        val hasExplicitSecret = Regex("""(?i)\b(otp|mpin|upi\s*pin|cvv|card\s*number|aadhaar)\b""").containsMatchIn(lower)
        val hasMoneyTransfer = Regex("""(?i)\b(rs\.?|₹|rupee|rupees|rupay)\s*\d+""").containsMatchIn(lower) &&
            (lower.contains("send") || lower.contains("bhejo") || lower.contains("pay") || lower.contains("transfer"))
        return (hasApp && hasAction) || hasExplicitSecret || hasMoneyTransfer
    }

    /**
     * Returns true if the text is predominantly a raw credential/secret assignment that must never
     * be persisted in ordinary assistant memory.
     */
    fun isPureSecretStatement(raw: String): Boolean {
        val lower = raw.lowercase().trim()
        return Regex("""(?i)^(?:mera|my|mere)?\s*(?:password|passcode|pin|mpin|upi\s*pin|atm\s*pin|cvv|otp|api\s*key)\s*(?:is|hai|:|=|-)?\s*\S+$""")
            .matches(lower)
    }

    fun redact(text: String): String {
        var result = text
        result = upiPinRegex.replace(result) { "${it.groupValues[1]} ••••" }
        result = otpRegex.replace(result) { "${it.groupValues[1]} ••••" }
        result = textPasswordRegex.replace(result) { "${it.groupValues[1]} ••••" }
        result = cardRegex.replace(result) { "•••• •••• ••••" }
        result = aadhaarRegex.replace(result) { "•••• •••• ••••" }
        return result
    }
    fun isLikelyBankingPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        val keywords = listOf(
            "upi", "paytm", "phonepe", "paisa", "nbu.paisa", "bhim", "yono", "sbi",
            "hdfc", "icici", "axisbank", "kotak", "netbanking", "bank", "cred",
            "groww", "zerodha", "upstox", "angelone", "mobikwik", "freecharge",
            "digilocker", "authenticator", "bitwarden", "lastpass", "1password",
        )
        return keywords.any { lower.contains(it) }
    }
}

object GuardRuntimeState {
    private val _activeProtectedPackage = MutableStateFlow<String?>(null)
    val activeProtectedPackage: StateFlow<String?> = _activeProtectedPackage.asStateFlow()

    private val _foregroundPackage = MutableStateFlow("")
    val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

    private val _accessibilityConnected = MutableStateFlow(false)
    val accessibilityConnected: StateFlow<Boolean> = _accessibilityConnected.asStateFlow()

    private val _orbServiceRunning = MutableStateFlow(false)
    val orbServiceRunning: StateFlow<Boolean> = _orbServiceRunning.asStateFlow()

    fun setActiveProtectedPackage(packageName: String?) {
        _activeProtectedPackage.value = packageName
    }

    fun setForegroundPackage(packageName: String) {
        _foregroundPackage.value = packageName
    }

    fun setAccessibilityConnected(connected: Boolean) {
        _accessibilityConnected.value = connected
    }

    fun setOrbServiceRunning(running: Boolean) {
        _orbServiceRunning.value = running
    }

    @Volatile
    var bankingGuardEnabled: Boolean = true

    @Volatile
    var pauseMicInProtected: Boolean = true

    @Volatile
    var hideOrbInProtected: Boolean = true

    @Volatile
    var protectedPackages: Set<String> = emptySet()
}
