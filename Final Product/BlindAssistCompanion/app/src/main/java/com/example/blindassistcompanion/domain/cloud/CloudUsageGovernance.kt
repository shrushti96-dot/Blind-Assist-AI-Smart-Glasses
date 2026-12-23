package com.example.blindassistcompanion.domain.cloud

import kotlinx.coroutines.flow.StateFlow
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.min

enum class CloudOperatingMode(val label: String) {
    LOCAL_FIRST_HYBRID("Local-First Hybrid"),
    LOCAL_ONLY_FREE("100% Free Local-Only")
}

data class CloudQuotaLimits(
    val operatingMode: CloudOperatingMode = CloudOperatingMode.LOCAL_FIRST_HYBRID,
    val dailySarvamAudioSecondsLimit: Int = 180,
    val monthlySarvamAudioSecondsLimit: Int = 1800,
    val dailyGeminiCallsLimit: Int = 15,
    val monthlyGeminiCallsLimit: Int = 150,
    val maxSingleAudioUploadSeconds: Int = 12,
    val allowCloudGeminiFallback: Boolean = true,
    val preferOnlineVisionWhenAvailable: Boolean = true
)

data class CloudUsageLedger(
    val dayKey: String,
    val monthKey: String,
    val dailySarvamAudioMs: Long = 0L,
    val monthlySarvamAudioMs: Long = 0L,
    val dailySarvamCalls: Int = 0,
    val monthlySarvamCalls: Int = 0,
    val dailyGeminiCalls: Int = 0,
    val monthlyGeminiCalls: Int = 0,
    val blockedVadSilenceCount: Int = 0,
    val blockedDuplicateCount: Int = 0,
    val blockedQuotaCount: Int = 0,
    val sarvamCreditExhausted: Boolean = false,
    val sarvamCooldownUntilEpochMs: Long = 0L,
    val geminiCreditExhausted: Boolean = false,
    val geminiCooldownUntilEpochMs: Long = 0L,
    val lastBlockedReason: String? = null
) {
    val dailySarvamSecondsUsed: Int
        get() = ((dailySarvamAudioMs + 999L) / 1000L).toInt()

    val monthlySarvamSecondsUsed: Int
        get() = ((monthlySarvamAudioMs + 999L) / 1000L).toInt()
}

sealed class CloudGateDecision {
    data object Allowed : CloudGateDecision()
    data class Denied(val reason: String, val isQuotaOrCreditExhausted: Boolean = false) : CloudGateDecision()
}

enum class CloudFailureKind {
    CREDIT_OR_QUOTA_EXHAUSTED,
    RATE_LIMITED,
    NETWORK_OR_TIMEOUT,
    OTHER_ERROR
}

object CloudGovernancePolicy {
    const val DUPLICATE_WINDOW_MS = 15_000L
    const val RATE_LIMIT_COOLDOWN_MS = 60_000L
    const val CREDIT_EXHAUSTED_COOLDOWN_MS = 6L * 60L * 60L * 1000L
    const val NETWORK_FAILURE_COOLDOWN_MS = 10_000L

    fun currentDayKey(nowEpochMs: Long = System.currentTimeMillis()): String {
        val epochDay = nowEpochMs / 86_400_000L
        return LocalDate.ofEpochDay(epochDay).toString()
    }

    fun currentMonthKey(nowEpochMs: Long = System.currentTimeMillis()): String {
        val date = LocalDate.ofEpochDay(nowEpochMs / 86_400_000L)
        return YearMonth.of(date.year, date.monthValue).toString()
    }

    fun rolloverLedger(ledger: CloudUsageLedger, nowEpochMs: Long = System.currentTimeMillis()): CloudUsageLedger {
        val today = currentDayKey(nowEpochMs)
        val thisMonth = currentMonthKey(nowEpochMs)
        var updated = ledger
        if (ledger.monthKey != thisMonth) {
            updated = updated.copy(
                dayKey = today,
                monthKey = thisMonth,
                dailySarvamAudioMs = 0L,
                monthlySarvamAudioMs = 0L,
                dailySarvamCalls = 0,
                monthlySarvamCalls = 0,
                dailyGeminiCalls = 0,
                monthlyGeminiCalls = 0,
                sarvamCreditExhausted = false,
                sarvamCooldownUntilEpochMs = 0L,
                geminiCreditExhausted = false,
                geminiCooldownUntilEpochMs = 0L,
                lastBlockedReason = null
            )
        } else if (ledger.dayKey != today) {
            updated = updated.copy(
                dayKey = today,
                dailySarvamAudioMs = 0L,
                dailySarvamCalls = 0,
                dailyGeminiCalls = 0,
                sarvamCreditExhausted = false,
                sarvamCooldownUntilEpochMs = 0L,
                geminiCreditExhausted = false,
                geminiCooldownUntilEpochMs = 0L,
                lastBlockedReason = null
            )
        }
        return updated
    }

    fun classifyHttpOrError(httpCode: Int?, message: String?): CloudFailureKind {
        val msg = message?.lowercase().orEmpty()
        return when {
            httpCode == 402 ||
                msg.contains("insufficient") ||
                msg.contains("credit") ||
                msg.contains("quota") ||
                msg.contains("billing") ||
                msg.contains("payment required") -> CloudFailureKind.CREDIT_OR_QUOTA_EXHAUSTED
            httpCode == 429 ||
                msg.contains("429") ||
                msg.contains("rate limit") ||
                msg.contains("too many requests") -> CloudFailureKind.RATE_LIMITED
            httpCode in listOf(502, 503, 504) ||
                msg.contains("timeout") ||
                msg.contains("timed out") ||
                msg.contains("unable to resolve") ||
                msg.contains("connect") ||
                msg.contains("network") -> CloudFailureKind.NETWORK_OR_TIMEOUT
            else -> CloudFailureKind.OTHER_ERROR
        }
    }

    fun fingerprintBytes(bytes: ByteArray, extraTag: String = ""): String {
        val md = MessageDigest.getInstance("SHA-256")
        if (extraTag.isNotEmpty()) {
            md.update(extraTag.toByteArray(Charsets.UTF_8))
        }
        val sliceLen = min(bytes.size, 65_536)
        md.update(bytes, 0, sliceLen)
        return md.digest().take(8).joinToString("") { "%02x".format(it) } + ":${bytes.size}"
    }
}

interface CloudUsageRepository {
    val limits: StateFlow<CloudQuotaLimits>
    val ledger: StateFlow<CloudUsageLedger>

    fun updateLimits(transform: (CloudQuotaLimits) -> CloudQuotaLimits)
    fun resetUsageAndCooldowns()

    fun tryBeginSarvamStt(audioDurationMs: Long, payloadFingerprint: String): CloudGateDecision
    fun recordSarvamSuccess(billableAudioMs: Long)
    fun recordSarvamFailure(httpCode: Int?, errorMessage: String?)
    fun recordVadSilenceBlocked()

    fun tryBeginGeminiVision(requestFingerprint: String): CloudGateDecision
    fun recordGeminiSuccess()
    fun recordGeminiFailure(httpCode: Int?, errorMessage: String?)
}
