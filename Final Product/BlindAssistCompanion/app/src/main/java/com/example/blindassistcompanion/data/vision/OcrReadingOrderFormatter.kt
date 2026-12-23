package com.example.blindassistcompanion.data.vision

import com.example.blindassistcompanion.domain.vision.OcrParagraph
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class RawOcrBlock(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val fromDevanagariRecognizer: Boolean,
    val blockIndex: Int = -1
)

/**
 * Reading-order reconstruction, noise suppression, paragraph segmentation,
 * and dual-recognizer deduplication (Latin + Devanagari).
 * Preserves verbatim text (numbers, names, dates, addresses) without unauthorized translation.
 */
object OcrReadingOrderFormatter {

    fun mergeAndOrderBlocks(blocks: List<RawOcrBlock>): String {
        return mergeIntoParagraphs(blocks).joinToString(separator = "\n") { it.text }.trim()
    }

    fun mergeIntoParagraphs(blocks: List<RawOcrBlock>): List<OcrParagraph> {
        val cleaned = blocks.mapNotNull { b ->
            val t = b.text.replace(Regex("\\s+"), " ").trim()
            if (t.isBlank()) {
                null
            } else if (isLikelyBackgroundSpeck(t)) {
                null
            } else {
                b.copy(text = t)
            }
        }
        if (cleaned.isEmpty()) return emptyList()

        // Prefer Devanagari recognizer blocks when genuine Devanagari script overlaps garbled Latin,
        // without letting 1-char Devanagari punctuation artifacts (e.g., ।) overwrite clean English words.
        val prioritized = cleaned.sortedWith(
            compareByDescending<RawOcrBlock> { containsSubstantialDevanagari(it.text) }
                .thenByDescending { it.fromDevanagariRecognizer && containsDevanagari(it.text) }
                .thenByDescending { !it.fromDevanagariRecognizer && containsCleanLatinWord(it.text) }
                .thenByDescending { it.text.length }
        )

        val deduped = mutableListOf<RawOcrBlock>()
        for (cand in prioritized) {
            val overlaps = deduped.any { existing ->
                val ratio = boxOverlapRatio(existing, cand)
                if (ratio < 0.42f) {
                    false
                } else if (containsDevanagari(cand.text) && !containsDevanagari(existing.text) && !containsCleanLatinWord(existing.text)) {
                    // Never allow garbled non-word Latin symbols to suppress a genuine Devanagari block.
                    false
                } else {
                    true
                }
            }
            if (!overlaps) {
                deduped.add(cand)
            }
        }

        // Order lines top-to-bottom, grouping horizontal reading baselines inside the same visual row.
        val ordered = deduped.sortedWith { a, b ->
            val minH = min(a.bottom - a.top, b.bottom - b.top).coerceAtLeast(14)
            val lineTol = minH * 0.55f
            val dy = a.top - b.top
            if (abs(dy) <= lineTol) {
                a.left.compareTo(b.left)
            } else {
                a.top.compareTo(b.top)
            }
        }

        // Group consecutive lines into visual paragraphs based on baseline vertical gaps or block height jumps.
        val paragraphs = mutableListOf<MutableList<RawOcrBlock>>()
        var currentGroup = mutableListOf<RawOcrBlock>()
        for (line in ordered) {
            if (currentGroup.isEmpty()) {
                currentGroup.add(line)
                continue
            }
            val prev = currentGroup.last()
            val prevH = (prev.bottom - prev.top).coerceAtLeast(16)
            val curH = (line.bottom - line.top).coerceAtLeast(16)
            val verticalGap = line.top - prev.bottom
            val sameVisualRow = abs(line.top - prev.top) <= min(prevH, curH) * 0.55f
            val bigParagraphBreak = !sameVisualRow && (verticalGap > max(prevH, curH) * 0.85f)
            val differentSourceBlock = prev.blockIndex >= 0 && line.blockIndex >= 0 &&
                prev.blockIndex != line.blockIndex &&
                prev.fromDevanagariRecognizer == line.fromDevanagariRecognizer &&
                verticalGap > min(prevH, curH) * 0.45f

            if (bigParagraphBreak || differentSourceBlock) {
                paragraphs.add(currentGroup)
                currentGroup = mutableListOf(line)
            } else {
                currentGroup.add(line)
            }
        }
        if (currentGroup.isNotEmpty()) {
            paragraphs.add(currentGroup)
        }

        // Stitch inline blocks on the same row cleanly with spaces, and distinct lines cleanly with newlines.
        return paragraphs.mapIndexed { idx, lines ->
            val joined = buildString {
                for (i in lines.indices) {
                    val item = lines[i]
                    if (i > 0) {
                        val p = lines[i - 1]
                        val minH = min(p.bottom - p.top, item.bottom - item.top).coerceAtLeast(14)
                        val sameRow = abs(item.top - p.top) <= minH * 0.55f
                        val horizGap = item.left - p.right
                        if (sameRow && horizGap <= minH * 2.0f) {
                            append(" ")
                        } else {
                            append("\n")
                        }
                    }
                    append(item.text)
                }
            }.trim()

            val firstLineH = lines.first().let { it.bottom - it.top }
            val avgH = lines.map { it.bottom - it.top }.average()
            val looksHeading = lines.size <= 2 &&
                joined.length in 3..64 &&
                (idx == 0 && paragraphs.size > 1 && firstLineH >= 24 && (joined == joined.uppercase() || avgH > 32.0))
            OcrParagraph(text = joined, isHeading = looksHeading)
        }.filter { it.text.isNotBlank() }
    }

    private fun isLikelyBackgroundSpeck(text: String): Boolean {
        if (text == "।" || text == "॥") return true
        val letterOrDigitCount = text.count {
            it in 'a'..'z' || it in 'A'..'Z' || it.isDigit() || it in '\u0904'..'\u0939' || it in '\u0958'..'\u0961'
        }
        if (letterOrDigitCount == 0) return true
        if (text.length == 1 && !text[0].isDigit() && text[0] !in '\u0904'..'\u0939') return true
        return false
    }

    private fun looksLikePureLatinAscii(text: String): Boolean =
        text.all { it.code < 128 } && text.any { it.isLetterOrDigit() }

    private fun containsCleanLatinWord(text: String): Boolean =
        Regex("[A-Za-z]{3,}").containsMatchIn(text)

    fun containsSubstantialDevanagari(text: String): Boolean =
        text.count { it in '\u0904'..'\u0939' || it in '\u0958'..'\u0961' } >= 2

    fun containsDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }
    fun containsLatin(text: String): Boolean = text.any { it in 'a'..'z' || it in 'A'..'Z' }

    private fun boxOverlapRatio(a: RawOcrBlock, b: RawOcrBlock): Float {
        val x1 = max(a.left, b.left)
        val y1 = max(a.top, b.top)
        val x2 = min(a.right, b.right)
        val y2 = min(a.bottom, b.bottom)
        val inter = ((x2 - x1).coerceAtLeast(0)) * ((y2 - y1).coerceAtLeast(0))
        if (inter == 0) return 0f
        val areaA = ((a.right - a.left).coerceAtLeast(1)) * ((a.bottom - a.top).coerceAtLeast(1))
        val areaB = ((b.right - b.left).coerceAtLeast(1)) * ((b.bottom - b.top).coerceAtLeast(1))
        return inter.toFloat() / min(areaA, areaB).toFloat()
    }
}
