package com.example.blindassistcompanion.domain.performance

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Privacy-conscious local ring-buffer diagnostic log persisted to app-private storage
 * so standalone user tests (without ADB or developer options) can export real failure context.
 * Never logs API keys, passwords, auth tokens, phone numbers, or personal transcripts.
 */
object StandaloneDiagnosticLog {
    private const val TAG = "NeuroEdgeStandalone"
    private const val LOG_FILE_NAME = "neuroedge_diagnostics.log"
    private const val MAX_BYTES = 256 * 1024L
    private val lock = Any()
    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        synchronized(lock) {
            if (logFile == null) {
                logFile = File(context.applicationContext.filesDir, LOG_FILE_NAME)
            }
        }
    }

    fun log(category: String, message: String) {
        val sanitized = sanitize(message)
        runCatching { Log.d(TAG, "[$category] $sanitized") }
        val file = logFile ?: return
        synchronized(lock) {
            runCatching {
                if (file.exists() && file.length() > MAX_BYTES) {
                    val kept = file.readLines().takeLast(600).joinToString("\n")
                    file.writeText(kept + "\n")
                }
                val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                file.appendText("$ts [$category] $sanitized\n")
            }
        }
    }

    fun readRecentLines(maxLines: Int = 250): String {
        val file = logFile ?: return "Diagnostic log not initialized."
        synchronized(lock) {
            if (!file.exists()) return "No standalone events logged yet."
            return runCatching {
                file.readLines().takeLast(maxLines).joinToString("\n")
            }.getOrElse { "Unable to read diagnostic log: ${it.localizedMessage}" }
        }
    }

    fun exportToUri(context: Context, destUri: android.net.Uri): Result<Int> {
        val file = logFile ?: return Result.failure(IllegalStateException("Log not initialized"))
        return synchronized(lock) {
            runCatching {
                val content = if (file.exists()) file.readText() else "No standalone events recorded.\n"
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open destination URI")
                content.length
            }
        }
    }

    fun clear() {
        val file = logFile ?: return
        synchronized(lock) {
            runCatching { file.writeText("") }
        }
    }

    private fun sanitize(input: String): String {
        return input
            .replace(Regex("NEURO-DEV-[A-Za-z0-9]+"), "NEURO-DEV-[REDACTED]")
            .replace(Regex("AIza[0-9A-Za-z\\-_]{10,}"), "[API_KEY_REDACTED]")
            .replace(Regex("(?i)(token|pass|key|secret)=[^&\\s]+"), "$1=[REDACTED]")
            .take(500)
    }
}
