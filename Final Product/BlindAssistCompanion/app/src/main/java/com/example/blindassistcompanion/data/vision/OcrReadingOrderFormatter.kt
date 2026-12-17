package com.example.blindassistcompanion.data.vision

import kotlin.math.max
import kotlin.math.min

data class RawOcrBlock(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val fromDevanagariRecognizer: Boolean
)

/**
 * Pure reading-order reconstruction and dual-recognizer deduplication (Latin + Devanagari).
 * Preserves verbatim text (numbers, names, addresses) without unauthorized translation.
 */
object OcrReadingOrderFormatter {

    fun mergeAndOrderBlocks(blocks: List<RawOcrBlock>): String {
        val cleaned = blocks.mapNotNull { b ->
            val t = b.text.trim()
            if (t.isBlank()) null else b.copy(text = t)
        }
        if (cleaned.isEmpty()) return ""

        // Prefer Devanagari recognizer blocks when overlapping with Latin blocks containing gibberish.
        val prioritized = cleaned.sortedWith(
            compareByDescending<RawOcrBlock> { containsDevanagari(it.text) }
                .thenByDescending { it.fromDevanagariRecognizer }
        )

        val deduped = mutableListOf<RawOcrBlock>()
        for (cand in prioritized) {
            val overlaps = deduped.any { existing -> boxOverlapRatio(existing, cand) >= 0.45f }
            if (!overlaps) {
                deduped.add(cand)
            }
        }

        // Group blocks on nearly the same vertical baseline into reading lines, then sort left-to-right.
        val lineSorted = deduped.sortedWith { a, b ->
            val lineTol = (min(a.bottom - a.top, b.bottom - b.top).coerceAtLeast(16)) * 0.6f
            val dy = a.top - b.top
            if (kotlin.math.abs(dy) <= lineTol) {
                a.left.compareTo(b.left)
            } else {
                a.top.compareTo(b.top)
            }
        }
        return lineSorted.joinToString(separator = "\n") { it.text }.trim()
    }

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
