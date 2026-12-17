package com.example.blindassistcompanion.data.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.blindassistcompanion.domain.vision.DominantColorResult
import com.example.blindassistcompanion.domain.vision.LocalColorAnalyzer
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic offline RGB/HSV center-ROI color analyzer requiring zero weights or network.
 */
@Singleton
class AndroidLocalColorAnalyzer @Inject constructor() : LocalColorAnalyzer {

    override fun analyzeCenterColor(imageBytes: ByteArray): Result<DominantColorResult> {
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty image bytes"))
        }
        val startNs = System.nanoTime()
        val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
            ?: return Result.failure(IllegalArgumentException("Unable to decode image for color analysis"))

        return try {
            val w = bitmap.width
            val h = bitmap.height
            val startX = (w * 0.35f).toInt().coerceIn(0, w - 1)
            val endX = (w * 0.65f).toInt().coerceIn(startX + 1, w)
            val startY = (h * 0.35f).toInt().coerceIn(0, h - 1)
            val endY = (h * 0.65f).toInt().coerceIn(startY + 1, h)

            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L

            val stepX = maxOf(1, (endX - startX) / 24)
            val stepY = maxOf(1, (endY - startY) / 24)
            var y = startY
            while (y < endY) {
                var x = startX
                while (x < endX) {
                    val p = bitmap.getPixel(x, y)
                    rSum += (p shr 16) and 0xFF
                    gSum += (p shr 8) and 0xFF
                    bSum += p and 0xFF
                    count++
                    x += stepX
                }
                y += stepY
            }
            bitmap.recycle()

            val safeCount = count.coerceAtLeast(1L)
            val rAvg = (rSum / safeCount).toInt().coerceIn(0, 255)
            val gAvg = (gSum / safeCount).toInt().coerceIn(0, 255)
            val bAvg = (bSum / safeCount).toInt().coerceIn(0, 255)

            val hsv = FloatArray(3)
            Color.RGBToHSV(rAvg, gAvg, bAvg, hsv)
            val (en, hi, mr) = classifyHsv(hsv[0], hsv[1], hsv[2])
            val hex = String.format(Locale.US, "#%02X%02X%02X", rAvg, gAvg, bAvg)
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)

            Result.success(
                DominantColorResult(
                    englishName = en,
                    hindiName = hi,
                    marathiName = mr,
                    hexCode = hex,
                    latencyMs = elapsedMs
                )
            )
        } catch (t: Throwable) {
            runCatching { bitmap.recycle() }
            Result.failure(t)
        }
    }

    private fun classifyHsv(hue: Float, sat: Float, value: Float): Triple<String, String, String> {
        if (value < 0.18f) return Triple("black", "काला", "काळा")
        if (sat < 0.16f) {
            return when {
                value > 0.80f -> Triple("white", "सफेद", "पांढरा")
                else -> Triple("gray", "स्लेटी", "राखाडी")
            }
        }
        return when {
            hue < 15f || hue >= 342f -> Triple("red", "लाल", "लाल")
            hue < 42f -> if (value < 0.50f) Triple("brown", "भूरा", "तपकिरी") else Triple("orange", "नारंगी", "नारिंगी")
            hue < 68f -> Triple("yellow", "पीला", "पिवळा")
            hue < 165f -> Triple("green", "हरा", "हिरवा")
            hue < 252f -> Triple("blue", "नीला", "निळा")
            hue < 300f -> Triple("purple", "बैंगनी", "जांभळा")
            else -> Triple("pink", "गुलाबी", "गुलाबी")
        }
    }
}
