package com.example.blindassistcompanion.domain.speech

import com.example.blindassistcompanion.domain.audio.AudioArbitrator
import com.example.blindassistcompanion.domain.audio.AudioPriority
import com.example.blindassistcompanion.domain.vision.OcrParagraph
import com.example.blindassistcompanion.domain.vision.OcrTextResult
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

data class ReadingChunk(
    val text: String,
    val pauseAfterMs: Long,
    val isHeading: Boolean,
    val locale: SupportedTtsLocale
)

/**
 * Separates OCR recognition from accessible spoken delivery.
 * Preserves verbatim document numbers, dates, and names while adding natural sentence/paragraph pauses,
 * spoken abbreviation expansion, and Pause / Continue / Repeat / Stop controls.
 */
object ReadingSpeechFormatter {

    private const val SENTENCE_PAUSE_MS = 320L
    private const val PARAGRAPH_PAUSE_MS = 680L
    private const val HEADING_PAUSE_MS = 620L

    private val abbreviationRegex = Regex("\\b(Dr|Mr|Mrs|Ms|Prof|No|Rs|St|Rd)\\.", RegexOption.IGNORE_CASE)
    private val timeRegex = Regex("\\b(\\d{1,2}:\\d{2})\\s*(a\\.m\\.|p\\.m\\.|am\\b|pm\\b)", RegexOption.IGNORE_CASE)

    fun buildReadingChunks(
        ocr: OcrTextResult,
        defaultLocale: SupportedTtsLocale
    ): List<ReadingChunk> {
        val paragraphs = if (ocr.paragraphs.isNotEmpty()) {
            ocr.paragraphs
        } else if (ocr.fullText.isNotBlank()) {
            ocr.fullText.split(Regex("\n\\s*\n+")).mapNotNull { block ->
                block.trim().takeIf { it.isNotBlank() }?.let { OcrParagraph(it, false) }
            }
        } else {
            emptyList()
        }
        if (paragraphs.isEmpty()) return emptyList()

        val chunks = mutableListOf<ReadingChunk>()
        paragraphs.forEachIndexed { pIdx, paragraph ->
            val cleanBlock = paragraph.text.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            val locale = resolveParagraphLocale(cleanBlock, defaultLocale)
            val isLastPara = pIdx == paragraphs.lastIndex

            if (paragraph.isHeading) {
                chunks.add(
                    ReadingChunk(
                        text = formatForSpeech(cleanBlock, locale),
                        pauseAfterMs = if (isLastPara) 120L else HEADING_PAUSE_MS,
                        isHeading = true,
                        locale = locale
                    )
                )
            } else {
                val sentences = splitIntoSentences(cleanBlock)
                sentences.forEachIndexed { sIdx, sentence ->
                    val isLastSentence = sIdx == sentences.lastIndex
                    val pauseMs = when {
                        isLastPara && isLastSentence -> 120L
                        isLastSentence -> PARAGRAPH_PAUSE_MS
                        else -> SENTENCE_PAUSE_MS
                    }
                    chunks.add(
                        ReadingChunk(
                            text = formatForSpeech(sentence, locale),
                            pauseAfterMs = pauseMs,
                            isHeading = false,
                            locale = locale
                        )
                    )
                }
            }
        }
        return chunks
    }

    fun splitIntoSentences(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            current.append(ch)
            val isBoundaryPunct = ch == '।' || ch == '?' || ch == '!' ||
                (ch == '.' && !isDecimalOrAbbreviation(text, i))
            if (isBoundaryPunct) {
                val nextIsSpaceOrEnd = (i == text.lastIndex) || text[i + 1].isWhitespace()
                if (nextIsSpaceOrEnd) {
                    val s = current.toString().trim()
                    if (s.isNotBlank()) out.add(s)
                    current.clear()
                }
            }
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotBlank()) out.add(tail)
        return out
    }

    private fun isDecimalOrAbbreviation(text: String, dotIndex: Int): Boolean {
        val prev = text.getOrNull(dotIndex - 1)
        val next = text.getOrNull(dotIndex + 1)
        if (prev?.isDigit() == true && next?.isDigit() == true) return true
        val start = (dotIndex - 6).coerceAtLeast(0)
        val windowToDot = text.substring(start, (dotIndex + 1).coerceAtMost(text.length))
        return abbreviationRegex.containsMatchIn(windowToDot) ||
            windowToDot.endsWith("a.m.", ignoreCase = true) ||
            windowToDot.endsWith("p.m.", ignoreCase = true) ||
            windowToDot.endsWith("a.", ignoreCase = true) ||
            windowToDot.endsWith("p.", ignoreCase = true)
    }

    fun formatForSpeech(text: String, locale: SupportedTtsLocale): String {
        var formatted = text
        if (locale == SupportedTtsLocale.EN_IN) {
            formatted = formatted.replace(Regex("\\bRs\\.?\\s*(\\d[\\d,]*(?:\\.\\d+)?)"), "Rupees $1")
            formatted = formatted.replace(Regex("₹\\s*(\\d[\\d,]*(?:\\.\\d+)?)"), "Rupees $1")
        }
        formatted = formatted.replace(timeRegex) { m ->
            val timePart = m.groupValues[1]
            val amPm = m.groupValues[2].replace(".", "").uppercase()
            "$timePart $amPm"
        }
        return formatted.replace(Regex("\\s+"), " ").trim()
    }

    private fun resolveParagraphLocale(text: String, fallback: SupportedTtsLocale): SupportedTtsLocale {
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        return when {
            hasDevanagari && fallback == SupportedTtsLocale.MR_IN -> SupportedTtsLocale.MR_IN
            hasDevanagari -> SupportedTtsLocale.HI_IN
            else -> SupportedTtsLocale.EN_IN
        }
    }
}

@Singleton
class AccessibleReadingController @Inject constructor(
    private val audioArbitrator: AudioArbitrator
) {
    @Volatile
    private var chunks: List<ReadingChunk> = emptyList()
    @Volatile
    private var currentIndex: Int = 0
    @Volatile
    var isPaused: Boolean = false
        private set
    @Volatile
    var isStopped: Boolean = false
        private set

    fun hasActiveDocument(): Boolean = chunks.isNotEmpty()

    suspend fun readDocument(ocr: OcrTextResult, defaultLocale: SupportedTtsLocale): Boolean {
        val built = ReadingSpeechFormatter.buildReadingChunks(ocr, defaultLocale)
        if (built.isEmpty()) return false
        chunks = built
        currentIndex = 0
        isPaused = false
        isStopped = false
        audioArbitrator.setRepeatableResponse(
            ocr.fullText.replace('\n', ' ').trim(),
            built.first().locale
        )
        return speakFromCurrentCursor()
    }

    suspend fun continueReading(fallbackLocale: SupportedTtsLocale): Boolean {
        if (chunks.isEmpty() || currentIndex >= chunks.size) {
            audioArbitrator.announceAndAwait(
                AudioPriority.ASSISTANT_RESPONSE,
                when (fallbackLocale) {
                    SupportedTtsLocale.EN_IN -> "Nothing to continue reading."
                    SupportedTtsLocale.HI_IN -> "आगे पढ़ने के लिए कोई पाठ नहीं है।"
                    SupportedTtsLocale.MR_IN -> "पुढे वाचण्यासाठी कोणताही मजकूर नाही."
                },
                fallbackLocale
            )
            return false
        }
        isPaused = false
        isStopped = false
        return speakFromCurrentCursor()
    }

    suspend fun repeatDocument(fallbackLocale: SupportedTtsLocale): Boolean {
        if (chunks.isEmpty()) {
            return audioArbitrator.repeatLastResponseAndAwait(fallbackLocale)
        }
        currentIndex = 0
        isPaused = false
        isStopped = false
        return speakFromCurrentCursor()
    }

    fun pause() {
        isPaused = true
        audioArbitrator.interruptAndClear()
    }

    fun stop() {
        isStopped = true
        isPaused = false
        audioArbitrator.interruptAndClear()
    }

    private suspend fun speakFromCurrentCursor(): Boolean {
        while (currentIndex < chunks.size && !isPaused && !isStopped) {
            val chunk = chunks[currentIndex]
            audioArbitrator.announceAndAwait(
                priority = AudioPriority.ASSISTANT_RESPONSE,
                text = chunk.text,
                locale = chunk.locale
            )
            if (isPaused || isStopped) break
            currentIndex++
            if (currentIndex < chunks.size && chunk.pauseAfterMs > 0L) {
                delay(chunk.pauseAfterMs)
            }
        }
        return !isPaused && !isStopped
    }
}
