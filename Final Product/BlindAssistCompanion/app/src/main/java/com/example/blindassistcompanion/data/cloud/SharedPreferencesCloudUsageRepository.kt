package com.example.blindassistcompanion.data.cloud

import android.content.Context
import com.example.blindassistcompanion.domain.cloud.CloudFailureKind
import com.example.blindassistcompanion.domain.cloud.CloudGateDecision
import com.example.blindassistcompanion.domain.cloud.CloudGovernancePolicy
import com.example.blindassistcompanion.domain.cloud.CloudOperatingMode
import com.example.blindassistcompanion.domain.cloud.CloudQuotaLimits
import com.example.blindassistcompanion.domain.cloud.CloudUsageLedger
import com.example.blindassistcompanion.domain.cloud.CloudUsageRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SharedPreferences-backed cloud budget guard with daily/monthly counters,
 * single-flight & payload deduplication, and credit-exhaustion cooldowns.
 */
@Singleton
class SharedPreferencesCloudUsageRepository(
    private val store: KeyValueStore,
    private val clockMs: () -> Long
) : CloudUsageRepository {

    interface KeyValueStore {
        fun getString(key: String, default: String): String
        fun getInt(key: String, default: Int): Int
        fun getLong(key: String, default: Long): Long
        fun getBoolean(key: String, default: Boolean): Boolean
        fun edit(block: Editor.() -> Unit)

        interface Editor {
            fun putString(key: String, value: String)
            fun putInt(key: String, value: Int)
            fun putLong(key: String, value: Long)
            fun putBoolean(key: String, value: Boolean)
        }
    }

    private class AndroidPrefsStore(context: Context) : KeyValueStore {
        private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
        override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
        override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
        override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
        override fun edit(block: KeyValueStore.Editor.() -> Unit) {
            val e = prefs.edit()
            block(object : KeyValueStore.Editor {
                override fun putString(key: String, value: String) { e.putString(key, value) }
                override fun putInt(key: String, value: Int) { e.putInt(key, value) }
                override fun putLong(key: String, value: Long) { e.putLong(key, value) }
                override fun putBoolean(key: String, value: Boolean) { e.putBoolean(key, value) }
            })
            e.apply()
        }
    }

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        store = AndroidPrefsStore(context),
        clockMs = { System.currentTimeMillis() }
    )

    companion object {
        private const val PREFS_NAME = "neuroedge_cloud_usage"
        private const val K_MODE = "operating_mode"
        private const val K_DAILY_SARVAM_SEC = "daily_sarvam_sec"
        private const val K_MONTHLY_SARVAM_SEC = "monthly_sarvam_sec"
        private const val K_DAILY_GEMINI = "daily_gemini_calls"
        private const val K_MONTHLY_GEMINI = "monthly_gemini_calls"
        private const val K_MAX_UPLOAD_SEC = "max_upload_sec"
        private const val K_ALLOW_GEMINI = "allow_gemini_fallback"
        private const val K_PREFER_ONLINE_VISION = "prefer_online_vision"

        private const val K_DAY_KEY = "ledger_day"
        private const val K_MONTH_KEY = "ledger_month"
        private const val K_DAY_SARVAM_MS = "used_day_sarvam_ms"
        private const val K_MONTH_SARVAM_MS = "used_month_sarvam_ms"
        private const val K_DAY_SARVAM_CALLS = "used_day_sarvam_calls"
        private const val K_MONTH_SARVAM_CALLS = "used_month_sarvam_calls"
        private const val K_DAY_GEMINI_CALLS = "used_day_gemini_calls"
        private const val K_MONTH_GEMINI_CALLS = "used_month_gemini_calls"
        private const val K_VAD_BLOCKS = "blocked_vad_count"
        private const val K_DUP_BLOCKS = "blocked_dup_count"
        private const val K_QUOTA_BLOCKS = "blocked_quota_count"
        private const val K_SARVAM_EXHAUSTED = "sarvam_exhausted"
        private const val K_SARVAM_COOLDOWN = "sarvam_cooldown_ms"
        private const val K_GEMINI_EXHAUSTED = "gemini_exhausted"
        private const val K_GEMINI_COOLDOWN = "gemini_cooldown_ms"
        private const val K_LAST_BLOCKED = "last_blocked_reason"
    }

    private val lock = Any()
    private val _limits = MutableStateFlow(loadLimits())
    override val limits: StateFlow<CloudQuotaLimits> = _limits.asStateFlow()

    private val _ledger = MutableStateFlow(CloudGovernancePolicy.rolloverLedger(loadLedger(), clockMs()))
    override val ledger: StateFlow<CloudUsageLedger> = _ledger.asStateFlow()

    private var sarvamInFlight = false
    private var lastSarvamFingerprint: String? = null
    private var lastSarvamRequestMs: Long = 0L

    private var geminiInFlight = false
    private var lastGeminiFingerprint: String? = null
    private var lastGeminiRequestMs: Long = 0L

    override fun updateLimits(transform: (CloudQuotaLimits) -> CloudQuotaLimits) {
        synchronized(lock) {
            val raw = transform(_limits.value)
            val sanitized = raw.copy(
                dailySarvamAudioSecondsLimit = raw.dailySarvamAudioSecondsLimit.coerceIn(0, 7_200),
                monthlySarvamAudioSecondsLimit = raw.monthlySarvamAudioSecondsLimit.coerceIn(0, 72_000),
                dailyGeminiCallsLimit = raw.dailyGeminiCallsLimit.coerceIn(0, 500),
                monthlyGeminiCallsLimit = raw.monthlyGeminiCallsLimit.coerceIn(0, 5_000),
                maxSingleAudioUploadSeconds = raw.maxSingleAudioUploadSeconds.coerceIn(3, 30)
            )
            _limits.value = sanitized
            persistLimits(sanitized)
        }
    }

    override fun resetUsageAndCooldowns() {
        synchronized(lock) {
            val now = clockMs()
            val clean = CloudUsageLedger(
                dayKey = CloudGovernancePolicy.currentDayKey(now),
                monthKey = CloudGovernancePolicy.currentMonthKey(now)
            )
            _ledger.value = clean
            sarvamInFlight = false
            geminiInFlight = false
            lastSarvamFingerprint = null
            lastGeminiFingerprint = null
            persistLedger(clean)
        }
    }

    override fun tryBeginSarvamStt(audioDurationMs: Long, payloadFingerprint: String): CloudGateDecision {
        synchronized(lock) {
            val now = clockMs()
            var current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            val lim = _limits.value

            if (lim.operatingMode == CloudOperatingMode.LOCAL_ONLY_FREE) {
                return deny(current, "Local-only free mode is enabled.", isExhausted = false)
            }
            if (sarvamInFlight) {
                current = current.copy(blockedDuplicateCount = current.blockedDuplicateCount + 1)
                return deny(current, "A speech request is already in progress.", isExhausted = false)
            }
            if (payloadFingerprint.isNotEmpty() &&
                payloadFingerprint == lastSarvamFingerprint &&
                (now - lastSarvamRequestMs) < CloudGovernancePolicy.DUPLICATE_WINDOW_MS
            ) {
                current = current.copy(blockedDuplicateCount = current.blockedDuplicateCount + 1)
                return deny(current, "Duplicate speech upload suppressed.", isExhausted = false)
            }
            if (current.sarvamCreditExhausted && now < current.sarvamCooldownUntilEpochMs) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Sarvam cloud credits are exhausted. Using local speech recognition.", isExhausted = true)
            }
            if (now < current.sarvamCooldownUntilEpochMs) {
                return deny(current, "Sarvam cloud is cooling down after an error. Using local speech recognition.", isExhausted = false)
            }
            val dailyCapMs = lim.dailySarvamAudioSecondsLimit * 1000L
            val monthlyCapMs = lim.monthlySarvamAudioSecondsLimit * 1000L
            val estMs = audioDurationMs.coerceAtLeast(100L)
            if (dailyCapMs <= 0L || current.dailySarvamAudioMs + estMs > dailyCapMs) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Daily cloud speech limit (${lim.dailySarvamAudioSecondsLimit}s) reached. Using offline mode.", isExhausted = true)
            }
            if (monthlyCapMs <= 0L || current.monthlySarvamAudioMs + estMs > monthlyCapMs) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Monthly cloud speech limit (${lim.monthlySarvamAudioSecondsLimit}s) reached. Using offline mode.", isExhausted = true)
            }

            sarvamInFlight = true
            lastSarvamFingerprint = payloadFingerprint
            lastSarvamRequestMs = now
            _ledger.value = current
            persistLedger(current)
            return CloudGateDecision.Allowed
        }
    }

    override fun recordSarvamSuccess(billableAudioMs: Long) {
        synchronized(lock) {
            val now = clockMs()
            val current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            sarvamInFlight = false
            val updated = current.copy(
                dailySarvamAudioMs = current.dailySarvamAudioMs + billableAudioMs.coerceAtLeast(0L),
                monthlySarvamAudioMs = current.monthlySarvamAudioMs + billableAudioMs.coerceAtLeast(0L),
                dailySarvamCalls = current.dailySarvamCalls + 1,
                monthlySarvamCalls = current.monthlySarvamCalls + 1,
                sarvamCreditExhausted = false,
                sarvamCooldownUntilEpochMs = 0L,
                lastBlockedReason = null
            )
            _ledger.value = updated
            persistLedger(updated)
        }
    }

    override fun recordSarvamFailure(httpCode: Int?, errorMessage: String?) {
        synchronized(lock) {
            val now = clockMs()
            val current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            sarvamInFlight = false
            val kind = CloudGovernancePolicy.classifyHttpOrError(httpCode, errorMessage)
            val updated = when (kind) {
                CloudFailureKind.CREDIT_OR_QUOTA_EXHAUSTED -> current.copy(
                    sarvamCreditExhausted = true,
                    sarvamCooldownUntilEpochMs = now + CloudGovernancePolicy.CREDIT_EXHAUSTED_COOLDOWN_MS,
                    lastBlockedReason = "Sarvam credits exhausted (code=$httpCode)."
                )
                CloudFailureKind.RATE_LIMITED -> current.copy(
                    sarvamCooldownUntilEpochMs = now + CloudGovernancePolicy.RATE_LIMIT_COOLDOWN_MS,
                    lastBlockedReason = "Sarvam rate limited; backing off 60s."
                )
                CloudFailureKind.NETWORK_OR_TIMEOUT -> current.copy(
                    sarvamCooldownUntilEpochMs = now + CloudGovernancePolicy.NETWORK_FAILURE_COOLDOWN_MS,
                    lastBlockedReason = "Sarvam network failure; fell back locally."
                )
                CloudFailureKind.OTHER_ERROR -> current.copy(
                    lastBlockedReason = errorMessage ?: "Sarvam request failed."
                )
            }
            _ledger.value = updated
            persistLedger(updated)
        }
    }

    override fun recordVadSilenceBlocked() {
        synchronized(lock) {
            val now = clockMs()
            val current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            val updated = current.copy(
                blockedVadSilenceCount = current.blockedVadSilenceCount + 1,
                lastBlockedReason = "Silence/noise blocked by local VAD (0 bytes sent)."
            )
            _ledger.value = updated
            persistLedger(updated)
        }
    }

    override fun tryBeginGeminiVision(requestFingerprint: String): CloudGateDecision {
        synchronized(lock) {
            val now = clockMs()
            var current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            val lim = _limits.value

            if (lim.operatingMode == CloudOperatingMode.LOCAL_ONLY_FREE || !lim.allowCloudGeminiFallback) {
                return deny(current, "Cloud Gemini vision fallback is disabled.", isExhausted = false)
            }
            if (geminiInFlight) {
                current = current.copy(blockedDuplicateCount = current.blockedDuplicateCount + 1)
                return deny(current, "A cloud vision request is already in progress.", isExhausted = false)
            }
            if (requestFingerprint.isNotEmpty() &&
                requestFingerprint == lastGeminiFingerprint &&
                (now - lastGeminiRequestMs) < CloudGovernancePolicy.DUPLICATE_WINDOW_MS
            ) {
                current = current.copy(blockedDuplicateCount = current.blockedDuplicateCount + 1)
                return deny(current, "Duplicate cloud vision query suppressed.", isExhausted = false)
            }
            if (current.geminiCreditExhausted && now < current.geminiCooldownUntilEpochMs) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Gemini cloud quota reached. Using local vision.", isExhausted = true)
            }
            if (now < current.geminiCooldownUntilEpochMs) {
                return deny(current, "Gemini cloud is cooling down. Using local vision.", isExhausted = false)
            }
            if (lim.dailyGeminiCallsLimit <= 0 || current.dailyGeminiCalls >= lim.dailyGeminiCallsLimit) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Daily Gemini limit (${lim.dailyGeminiCallsLimit}) reached. Using local vision.", isExhausted = true)
            }
            if (lim.monthlyGeminiCallsLimit <= 0 || current.monthlyGeminiCalls >= lim.monthlyGeminiCallsLimit) {
                current = current.copy(blockedQuotaCount = current.blockedQuotaCount + 1)
                return deny(current, "Monthly Gemini limit (${lim.monthlyGeminiCallsLimit}) reached. Using local vision.", isExhausted = true)
            }

            geminiInFlight = true
            lastGeminiFingerprint = requestFingerprint
            lastGeminiRequestMs = now
            _ledger.value = current
            persistLedger(current)
            return CloudGateDecision.Allowed
        }
    }

    override fun recordGeminiSuccess() {
        synchronized(lock) {
            val now = clockMs()
            val current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            geminiInFlight = false
            val updated = current.copy(
                dailyGeminiCalls = current.dailyGeminiCalls + 1,
                monthlyGeminiCalls = current.monthlyGeminiCalls + 1,
                geminiCreditExhausted = false,
                geminiCooldownUntilEpochMs = 0L,
                lastBlockedReason = null
            )
            _ledger.value = updated
            persistLedger(updated)
        }
    }

    override fun recordGeminiFailure(httpCode: Int?, errorMessage: String?) {
        synchronized(lock) {
            val now = clockMs()
            val current = CloudGovernancePolicy.rolloverLedger(_ledger.value, now)
            geminiInFlight = false
            val kind = CloudGovernancePolicy.classifyHttpOrError(httpCode, errorMessage)
            val updated = when (kind) {
                CloudFailureKind.CREDIT_OR_QUOTA_EXHAUSTED -> current.copy(
                    geminiCreditExhausted = true,
                    geminiCooldownUntilEpochMs = now + CloudGovernancePolicy.CREDIT_EXHAUSTED_COOLDOWN_MS,
                    lastBlockedReason = "Gemini quota exhausted."
                )
                CloudFailureKind.RATE_LIMITED -> current.copy(
                    geminiCooldownUntilEpochMs = now + CloudGovernancePolicy.RATE_LIMIT_COOLDOWN_MS,
                    lastBlockedReason = "Gemini rate limited; backing off 60s."
                )
                CloudFailureKind.NETWORK_OR_TIMEOUT -> current.copy(
                    geminiCooldownUntilEpochMs = now + CloudGovernancePolicy.NETWORK_FAILURE_COOLDOWN_MS,
                    lastBlockedReason = "Gemini network error; fell back locally."
                )
                CloudFailureKind.OTHER_ERROR -> current.copy(
                    lastBlockedReason = errorMessage ?: "Gemini request failed."
                )
            }
            _ledger.value = updated
            persistLedger(updated)
        }
    }

    private fun deny(ledger: CloudUsageLedger, reason: String, isExhausted: Boolean): CloudGateDecision.Denied {
        val updated = ledger.copy(lastBlockedReason = reason)
        _ledger.value = updated
        persistLedger(updated)
        return CloudGateDecision.Denied(reason, isExhausted)
    }

    private fun loadLimits(): CloudQuotaLimits {
        val mode = runCatching {
            CloudOperatingMode.valueOf(store.getString(K_MODE, CloudOperatingMode.LOCAL_FIRST_HYBRID.name))
        }.getOrDefault(CloudOperatingMode.LOCAL_FIRST_HYBRID)
        return CloudQuotaLimits(
            operatingMode = mode,
            dailySarvamAudioSecondsLimit = store.getInt(K_DAILY_SARVAM_SEC, 180),
            monthlySarvamAudioSecondsLimit = store.getInt(K_MONTHLY_SARVAM_SEC, 1800),
            dailyGeminiCallsLimit = store.getInt(K_DAILY_GEMINI, 15),
            monthlyGeminiCallsLimit = store.getInt(K_MONTHLY_GEMINI, 150),
            maxSingleAudioUploadSeconds = store.getInt(K_MAX_UPLOAD_SEC, 12),
            allowCloudGeminiFallback = store.getBoolean(K_ALLOW_GEMINI, true),
            preferOnlineVisionWhenAvailable = store.getBoolean(K_PREFER_ONLINE_VISION, true)
        )
    }

    private fun persistLimits(lim: CloudQuotaLimits) {
        store.edit {
            putString(K_MODE, lim.operatingMode.name)
            putInt(K_DAILY_SARVAM_SEC, lim.dailySarvamAudioSecondsLimit)
            putInt(K_MONTHLY_SARVAM_SEC, lim.monthlySarvamAudioSecondsLimit)
            putInt(K_DAILY_GEMINI, lim.dailyGeminiCallsLimit)
            putInt(K_MONTHLY_GEMINI, lim.monthlyGeminiCallsLimit)
            putInt(K_MAX_UPLOAD_SEC, lim.maxSingleAudioUploadSeconds)
            putBoolean(K_ALLOW_GEMINI, lim.allowCloudGeminiFallback)
            putBoolean(K_PREFER_ONLINE_VISION, lim.preferOnlineVisionWhenAvailable)
        }
    }

    private fun loadLedger(): CloudUsageLedger {
        val now = clockMs()
        return CloudUsageLedger(
            dayKey = store.getString(K_DAY_KEY, CloudGovernancePolicy.currentDayKey(now)),
            monthKey = store.getString(K_MONTH_KEY, CloudGovernancePolicy.currentMonthKey(now)),
            dailySarvamAudioMs = store.getLong(K_DAY_SARVAM_MS, 0L),
            monthlySarvamAudioMs = store.getLong(K_MONTH_SARVAM_MS, 0L),
            dailySarvamCalls = store.getInt(K_DAY_SARVAM_CALLS, 0),
            monthlySarvamCalls = store.getInt(K_MONTH_SARVAM_CALLS, 0),
            dailyGeminiCalls = store.getInt(K_DAY_GEMINI_CALLS, 0),
            monthlyGeminiCalls = store.getInt(K_MONTH_GEMINI_CALLS, 0),
            blockedVadSilenceCount = store.getInt(K_VAD_BLOCKS, 0),
            blockedDuplicateCount = store.getInt(K_DUP_BLOCKS, 0),
            blockedQuotaCount = store.getInt(K_QUOTA_BLOCKS, 0),
            sarvamCreditExhausted = store.getBoolean(K_SARVAM_EXHAUSTED, false),
            sarvamCooldownUntilEpochMs = store.getLong(K_SARVAM_COOLDOWN, 0L),
            geminiCreditExhausted = store.getBoolean(K_GEMINI_EXHAUSTED, false),
            geminiCooldownUntilEpochMs = store.getLong(K_GEMINI_COOLDOWN, 0L),
            lastBlockedReason = store.getString(K_LAST_BLOCKED, "").ifBlank { null }
        )
    }

    private fun persistLedger(l: CloudUsageLedger) {
        store.edit {
            putString(K_DAY_KEY, l.dayKey)
            putString(K_MONTH_KEY, l.monthKey)
            putLong(K_DAY_SARVAM_MS, l.dailySarvamAudioMs)
            putLong(K_MONTH_SARVAM_MS, l.monthlySarvamAudioMs)
            putInt(K_DAY_SARVAM_CALLS, l.dailySarvamCalls)
            putInt(K_MONTH_SARVAM_CALLS, l.monthlySarvamCalls)
            putInt(K_DAY_GEMINI_CALLS, l.dailyGeminiCalls)
            putInt(K_MONTH_GEMINI_CALLS, l.monthlyGeminiCalls)
            putInt(K_VAD_BLOCKS, l.blockedVadSilenceCount)
            putInt(K_DUP_BLOCKS, l.blockedDuplicateCount)
            putInt(K_QUOTA_BLOCKS, l.blockedQuotaCount)
            putBoolean(K_SARVAM_EXHAUSTED, l.sarvamCreditExhausted)
            putLong(K_SARVAM_COOLDOWN, l.sarvamCooldownUntilEpochMs)
            putBoolean(K_GEMINI_EXHAUSTED, l.geminiCreditExhausted)
            putLong(K_GEMINI_COOLDOWN, l.geminiCooldownUntilEpochMs)
            putString(K_LAST_BLOCKED, l.lastBlockedReason.orEmpty())
        }
    }
}
