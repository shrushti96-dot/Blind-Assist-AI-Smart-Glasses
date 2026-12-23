package com.example.blindassistcompanion.data.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.blindassistcompanion.domain.performance.PipelineProfiler
import com.example.blindassistcompanion.domain.performance.PipelineStage
import com.example.blindassistcompanion.domain.performance.StandaloneDiagnosticLog
import com.example.blindassistcompanion.domain.vision.OcrTextResult
import com.example.blindassistcompanion.domain.vision.OfflineOcrEngine
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Bundled Google ML Kit Text Recognition v2 engine (Latin + Devanagari).
 * Includes fast 0-degree path plus adaptive contrast stretch and 90/270/180 orientation
 * fallback when raw upright recognition returns empty or minimal text.
 */
@Singleton
class MlKitOcrEngine @Inject constructor() : OfflineOcrEngine {

    companion object {
        private const val TAG = "NeuroEdgeOcr"
        private const val BLUR_VARIANCE_THRESHOLD = 38.0f
        private const val SOFT_SHARPNESS_THRESHOLD = 65.0f
        private const val DARK_LUMINANCE_THRESHOLD = 28.0f
        private const val OVEREXPOSED_LUMINANCE_THRESHOLD = 235.0f
        private const val MIN_READABLE_CHARS = 24
    }

    private val latinClient by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val devanagariClient by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    override suspend fun recognizeText(imageBytes: ByteArray): Result<OcrTextResult> = withContext(Dispatchers.Default) {
        if (imageBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Empty image bytes"))
        }
        try {
            val startNs = PipelineProfiler.nowNs()
            val decodeStart = PipelineProfiler.nowNs()
            val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                ?: return@withContext Result.failure(IllegalArgumentException("Unable to decode image for OCR"))
            PipelineProfiler.record(PipelineStage.JPEG_DECODE, PipelineProfiler.elapsedMsSince(decodeStart), isCold = false)

            val (sharpness, meanLuma) = estimateSharpnessAndLuma(bitmap)
            val isOverexposed = meanLuma > OVEREXPOSED_LUMINANCE_THRESHOLD
            val isBlurryOrDark = sharpness < BLUR_VARIANCE_THRESHOLD || meanLuma < DARK_LUMINANCE_THRESHOLD

            var bestBlocks = runDualRecognizers(bitmap, 0)
            var bestText = OcrReadingOrderFormatter.mergeIntoParagraphs(bestBlocks)
                .joinToString("\n\n") { it.text }.trim()
            var bestScore = scoreReadableText(bestText)
            var usedPass = "raw-0"

            // If upright pass found sparse/noisy text, soft focus, or dim contrast, run sharpened contrast pass + rotations
            val needsEnhancedPass = bestText.length < MIN_READABLE_CHARS ||
                bestScore < 20 ||
                sharpness < SOFT_SHARPNESS_THRESHOLD ||
                meanLuma < 85.0f
            if (needsEnhancedPass && !isOverexposed) {
                val prepStart = PipelineProfiler.nowNs()
                val enhanced = buildContrastStretchedBitmap(bitmap)
                PipelineProfiler.record(PipelineStage.IMAGE_PREPROCESS, PipelineProfiler.elapsedMsSince(prepStart), isCold = false)
                try {
                    val rotations = if (bestScore >= 36) intArrayOf(0) else intArrayOf(0, 90, 270, 180)
                    for (rot in rotations) {
                        val candBlocks = runDualRecognizers(enhanced, rot)
                        val candText = OcrReadingOrderFormatter.mergeIntoParagraphs(candBlocks)
                            .joinToString("\n\n") { it.text }.trim()
                        val candScore = scoreReadableText(candText)
                        if (candScore > bestScore + 2 || (candScore == bestScore && candText.length > bestText.length)) {
                            bestBlocks = candBlocks
                            bestText = candText
                            bestScore = candScore
                            usedPass = "enhanced-$rot"
                            if (rot == 0 && bestScore >= 48) break
                        }
                    }
                } finally {
                    if (enhanced !== bitmap) enhanced.recycle()
                }
            }
            bitmap.recycle()

            val rawParagraphs = OcrReadingOrderFormatter.mergeIntoParagraphs(bestBlocks)
            val rawMerged = rawParagraphs.joinToString(separator = "\n\n") { it.text }.trim()
            val isDarkOrEnhancementNoise =
                (meanLuma < 42.0f && rawMerged.length < 6) ||
                    (usedPass.startsWith("enhanced") && bestScore < 6 && rawMerged.length < 4 && rawMerged.none { it.isDigit() })
            val paragraphs = if (isDarkOrEnhancementNoise) emptyList() else rawParagraphs
            val merged = if (isDarkOrEnhancementNoise) "" else rawMerged
            val reportedBlocks = if (isDarkOrEnhancementNoise) 0 else bestBlocks.size
            val elapsedMs = PipelineProfiler.elapsedMsSince(startNs)
            PipelineProfiler.record(PipelineStage.OCR_E2E, elapsedMs, isCold = false)

            StandaloneDiagnosticLog.log(
                "OCR",
                "mode=$usedPass ms=$elapsedMs chars=${merged.length} blocks=$reportedBlocks sharp=${sharpness.toInt()} luma=${meanLuma.toInt()}"
            )
            Log.d(
                TAG,
                "OCR [$usedPass] completed in ${elapsedMs}ms chars=${merged.length} paragraphs=${paragraphs.size} blocks=$reportedBlocks sharpness=${sharpness.toInt()} luma=${meanLuma.toInt()}"
            )
            Result.success(
                OcrTextResult(
                    fullText = merged,
                    blockCount = reportedBlocks,
                    containsDevanagari = OcrReadingOrderFormatter.containsDevanagari(merged),
                    containsLatin = OcrReadingOrderFormatter.containsLatin(merged),
                    isBlurryOrDark = isBlurryOrDark,
                    sharpnessScore = sharpness,
                    meanLuminance = meanLuma,
                    latencyMs = elapsedMs,
                    paragraphs = paragraphs,
                    isOverexposed = isOverexposed
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "OCR failed: ${t.localizedMessage}", t)
            Result.failure(t)
        }
    }

    private suspend fun runDualRecognizers(bitmap: Bitmap, rotationDeg: Int): List<RawOcrBlock> {
        val inputImage = InputImage.fromBitmap(bitmap, rotationDeg)
        val latinRes = latinClient.process(inputImage).await()
        val devanagariRes = devanagariClient.process(inputImage).await()
        return collectRawBlocks(latinRes, fromDevanagari = false) +
            collectRawBlocks(devanagariRes, fromDevanagari = true)
    }

    private fun buildContrastStretchedBitmap(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)

        val hist = IntArray(256)
        val step = if (pixels.size > 400_000) 4 else 2
        var totalSamples = 0
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            val l = ((((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8).coerceIn(0, 255)
            hist[l]++
            totalSamples++
            i += step
        }

        val lowTarget = (totalSamples * 0.02f).toInt()
        val highTarget = (totalSamples * 0.98f).toInt()
        var acc = 0
        var minL = 0
        var maxL = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= lowTarget) {
                minL = v
                break
            }
        }
        acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= highTarget) {
                maxL = v
                break
            }
        }
        val span = (maxL - minL).coerceAtLeast(24).toFloat()
        val lut = IntArray(256) { v ->
            (((v - minL) * 255f) / span).toInt().coerceIn(0, 255)
        }
        for (idx in pixels.indices) {
            val p = pixels[idx]
            val r = lut[(p shr 16) and 0xFF]
            val g = lut[(p shr 8) and 0xFF]
            val b = lut[p and 0xFF]
            pixels[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        // Mild unsharp filter (5-tap luminance-preserving edge boost) for fixed-focus OV3660 strokes
        val sharpened = IntArray(pixels.size)
        pixels.copyInto(sharpened)
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = pixels[idx]
                val u = pixels[idx - w]
                val d = pixels[idx + w]
                val l = pixels[idx - 1]
                val rPx = pixels[idx + 1]
                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF
                val sr = (cr * 3 - (((u shr 16) and 0xFF) + ((d shr 16) and 0xFF) + ((l shr 16) and 0xFF) + ((rPx shr 16) and 0xFF)) / 2)
                    .coerceIn(0, 255)
                val sg = (cg * 3 - (((u shr 8) and 0xFF) + ((d shr 8) and 0xFF) + ((l shr 8) and 0xFF) + ((rPx shr 8) and 0xFF)) / 2)
                    .coerceIn(0, 255)
                val sb = (cb * 3 - ((u and 0xFF) + (d and 0xFF) + (l and 0xFF) + (rPx and 0xFF)) / 2)
                    .coerceIn(0, 255)
                sharpened[idx] = (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
            }
        }
        return Bitmap.createBitmap(sharpened, w, h, Bitmap.Config.ARGB_8888)
    }

    override fun close() {
        runCatching { latinClient.close() }
        runCatching { devanagariClient.close() }
    }

    private fun collectRawBlocks(visionText: Text, fromDevanagari: Boolean): List<RawOcrBlock> {
        return visionText.textBlocks.flatMapIndexed { blockIdx, block ->
            if (block.lines.isEmpty()) {
                val rect = block.boundingBox ?: return@flatMapIndexed emptyList()
                listOf(RawOcrBlock(block.text, rect.left, rect.top, rect.right, rect.bottom, fromDevanagari, blockIdx))
            } else {
                block.lines.mapNotNull { line ->
                    val rect = line.boundingBox ?: return@mapNotNull null
                    RawOcrBlock(line.text, rect.left, rect.top, rect.right, rect.bottom, fromDevanagari, blockIdx)
                }
            }
        }
    }

    private fun scoreReadableText(text: String): Int {
        if (text.isBlank()) return 0
        var letters = 0
        var symbols = 0
        for (ch in text) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' || ch.isDigit() -> letters++
                ch in '\u0904'..'\u0939' || ch in '\u0958'..'\u0961' -> letters += 2
                ch in '\u0900'..'\u097F' -> letters++
                !ch.isWhitespace() -> symbols++
            }
        }
        return (letters - symbols * 2).coerceAtLeast(0)
    }

    private fun estimateSharpnessAndLuma(bitmap: Bitmap): Pair<Float, Float> {
        val sampleW = 160
        val sampleH = 120
        val small = Bitmap.createScaledBitmap(bitmap, sampleW, sampleH, false)
        val pixels = IntArray(sampleW * sampleH)
        small.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
        small.recycle()

        val luma = FloatArray(pixels.size)
        var sumLuma = 0f
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            luma[i] = y
            sumLuma += y
        }
        val meanLuma = sumLuma / luma.size.toFloat()

        // Simple 4-neighbor discrete Laplacian energy for focus estimation
        var lapSum = 0.0
        var lapSqSum = 0.0
        var count = 0
        for (row in 1 until sampleH - 1) {
            for (col in 1 until sampleW - 1) {
                val idx = row * sampleW + col
                val lap = (4f * luma[idx] - luma[idx - 1] - luma[idx + 1] - luma[idx - sampleW] - luma[idx + sampleW]).toDouble()
                lapSum += lap
                lapSqSum += lap * lap
                count++
            }
        }
        val meanLap = lapSum / count.coerceAtLeast(1)
        val variance = (lapSqSum / count.coerceAtLeast(1) - meanLap * meanLap).toFloat().coerceAtLeast(0f)
        return variance to meanLuma
    }
}
